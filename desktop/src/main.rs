mod tv_player;

use adw::prelude::*;
use gtk::glib;
use mpv_engine::PlaybackEvent;
use serde_json::{Value, json};
use std::cell::{Cell, RefCell};
use std::io::{BufRead, BufReader, Write};
use std::process::{Command, Stdio};
use std::rc::Rc;
use std::sync::{
    Arc,
    atomic::{AtomicI32, Ordering},
    mpsc,
};
use std::time::Duration;
use tv_player::TvPlayer;

fn backend(
    requests: mpsc::Receiver<Value>,
    replies: mpsc::Sender<Value>,
    pid: Arc<AtomicI32>,
) -> Result<(), String> {
    let path = std::env::var("KINO_BACKEND")
        .map_err(|_| "KINO_BACKEND is not set; run the installer".to_string())?;
    let mut child = Command::new(path)
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .spawn()
        .map_err(|err| err.to_string())?;
    pid.store(child.id() as i32, Ordering::Release);
    let mut input = child.stdin.take().ok_or("Missing backend input")?;
    let mut output = BufReader::new(child.stdout.take().ok_or("Missing backend output")?);
    let result = (|| {
        for request in requests {
            writeln!(input, "{request}").map_err(|err| err.to_string())?;
            input.flush().map_err(|err| err.to_string())?;
            let mut line = String::new();
            if output.read_line(&mut line).map_err(|err| err.to_string())? == 0 {
                return Err("Backend exited".to_string());
            }
            let response = serde_json::from_str(&line).map_err(|err| err.to_string())?;
            if replies.send(response).is_err() {
                break;
            }
        }
        Ok(())
    })();
    drop(input);
    let _ = child.wait();
    pid.store(0, Ordering::Release);
    result
}

struct Ui {
    pages: RefCell<Vec<Value>>,
    pending: Cell<bool>,
    poll_pending: Cell<bool>,
    playback_active: Cell<bool>,
    file_loaded: Cell<bool>,
    pending_subtitle: RefCell<Option<Option<String>>>,
    subtitle_options: RefCell<Value>,
    subtitle_error: RefCell<Option<String>>,
    updating_subtitles: Cell<bool>,
    subtitles: gtk::DropDown,
    playback_id: Cell<i64>,
    resume_ms: Cell<i64>,
    ignore_poll: Cell<bool>,
    subtitle_status: gtk::Label,
    playback_status: gtk::Label,
    send: mpsc::Sender<Value>,
    header: gtk::Box,
    back: gtk::Button,
    list: gtk::ListBox,
    title: gtk::Label,
    status: gtk::Label,
    player: TvPlayer,
}

impl Ui {
    fn request(&self, mut value: Value) {
        if self.pending.get() {
            return;
        }
        let new_playback = value["command"] == "play" || value["command"] == "stop";
        if new_playback {
            self.add_progress(&mut value);
        }
        if self.send.send(value).is_err() {
            self.status.set_text("Backend is unavailable");
            return;
        }
        if new_playback {
            self.ignore_poll.set(true);
            self.playback_active.set(true);
            self.resume_ms.set(0);
            self.file_loaded.set(false);
            *self.pending_subtitle.borrow_mut() = None;
            *self.subtitle_error.borrow_mut() = None;
            if let Err(error) = self.player.stop() {
                self.playback_status.set_text(&error);
            }
        }
        self.pending.set(true);
        self.header.set_sensitive(false);
        self.list.set_sensitive(false);
        self.status.set_text("Loading…");
    }

    fn render(self: &Rc<Self>) {
        while let Some(child) = self.list.first_child() {
            self.list.remove(&child);
        }
        let pages = self.pages.borrow();
        self.back.set_sensitive(pages.len() > 1);
        let Some(page) = pages.last() else { return };
        self.title.set_text(page["title"].as_str().unwrap_or("Kino"));
        let Some(rows) = page["rows"].as_array() else { return };
        if rows.is_empty() {
            self.list.append(&gtk::Label::new(Some("No results")));
        }
        for item in rows {
            let button = gtk::Button::new();
            button.add_css_class("flat");
            let content = gtk::Box::new(gtk::Orientation::Vertical, 4);
            let name = gtk::Label::new(item["title"].as_str());
            name.set_xalign(0.0);
            name.set_wrap(true);
            name.add_css_class("heading");
            content.append(&name);
            let details = gtk::Label::new(item["description"].as_str());
            details.set_xalign(0.0);
            details.set_wrap(true);
            details.add_css_class("dim-label");
            content.append(&details);
            button.set_child(Some(&content));
            let weak = Rc::downgrade(self);
            let action = item["action"].clone();
            button.connect_clicked(move |_| {
                if let Some(ui) = weak.upgrade() {
                    ui.request(action.clone());
                }
            });
            self.list.append(&button);
        }
    }

    fn apply_subtitle(&self, path: Option<&str>) {
        *self.subtitle_error.borrow_mut() = self.player.select_subtitle(path).err();
    }

    fn receive_playback(&self, reply: &Value) {
        self.playback_id.set(reply["playbackId"].as_i64().unwrap_or(0));
        let state = reply["status"].as_str().unwrap_or("");
        if state == "Preparing stream…" {
            let peers = reply["stats"]["peers"].as_i64().unwrap_or(0);
            let seeders = reply["stats"]["seeders"].as_i64().unwrap_or(0);
            self.playback_status
                .set_text(&format!("{state} · {peers} peers · {seeders} seeds"));
        } else if state != "Playing" || !self.file_loaded.get() {
            self.playback_status.set_text(state);
        }
        if let Some(events) = reply["events"].as_array() {
            for event in events {
                if let Some(url) = event["stream"].as_str() {
                    self.file_loaded.set(false);
                    self.resume_ms.set(event["resumeMs"].as_i64().unwrap_or(0));
                    if let Err(error) = self.player.load(url) {
                        self.playback_status.set_text(&error);
                    }
                }
                if let Some(track) = event.get("subtitle") {
                    let path = track.as_str();
                    if self.file_loaded.get() {
                        self.apply_subtitle(path);
                    } else {
                        *self.pending_subtitle.borrow_mut() = Some(path.map(str::to_owned));
                    }
                }
            }
        }
        let subs = &reply["subtitles"];
        self.updating_subtitles.set(true);
        if *self.subtitle_options.borrow() != subs["options"] {
            let labels = gtk::StringList::new(&["Subtitles off"]);
            if let Some(options) = subs["options"].as_array() {
                for option in options {
                    if let Some(label) = option["label"].as_str() {
                        labels.append(label);
                    }
                }
            }
            self.subtitles.set_model(Some(&labels));
            *self.subtitle_options.borrow_mut() = subs["options"].clone();
        }
        let active = subs["loading"]
            .as_str()
            .or_else(|| subs["selected"].as_str())
            .unwrap_or("off");
        let index = subs["options"]
            .as_array()
            .and_then(|options| options.iter().position(|option| option["id"] == active))
            .map_or(0, |index| index as u32 + 1);
        self.subtitles.set_selected(index);
        self.subtitles.set_sensitive(state == "Playing");
        self.updating_subtitles.set(false);
        let message = if subs["searching"] == true {
            "Finding subtitles…"
        } else if subs["loading"].is_string() {
            "Downloading subtitles…"
        } else {
            subs["message"].as_str().unwrap_or("")
        };
        let error = self.subtitle_error.borrow();
        self.subtitle_status.set_text(error.as_deref().unwrap_or(message));
        if state != "Preparing stream…" && state != "Playing" {
            self.playback_active.set(false);
        }
    }

    fn add_progress(&self, value: &mut Value) {
        if self.file_loaded.get() && self.resume_ms.get() == 0
            && let Some((position_ms, duration_ms)) = self.player.progress()
        {
            value["progress"] = json!({"id": self.playback_id.get(), "positionMs": position_ms, "durationMs": duration_ms});
        }
    }

    fn poll(&self) {
        let mut request = json!({"command": "playback_state"});
        self.add_progress(&mut request);
        if self.playback_active.get()
            && !self.pending.get()
            && !self.poll_pending.get()
            && self.send.send(request).is_ok()
        {
            self.poll_pending.set(true);
        }
    }

    fn receive(self: &Rc<Self>, reply: Value) {
        if reply["poll"] == true {
            self.poll_pending.set(false);
            if !self.ignore_poll.get() {
                if let Some(error) = reply["error"].as_str() {
                    self.status.set_text(error);
                } else {
                    self.receive_playback(&reply);
                }
            }
            return;
        }
        self.ignore_poll.set(false);
        self.pending.set(false);
        self.header.set_sensitive(true);
        self.list.set_sensitive(true);
        if let Some(error) = reply["error"].as_str() {
            self.status.set_text(error);
        } else if reply["playback"] == true {
            self.receive_playback(&reply);
            self.status.set_text("Ready");
        } else {
            self.pages.borrow_mut().push(reply);
            self.render();
            self.status.set_text("Ready");
        }
    }
}

fn activate(app: &adw::Application) {
    if let Some(window) = app.active_window() {
        window.present();
        return;
    }
    let window = adw::ApplicationWindow::builder()
        .application(app)
        .title("Kino")
        .default_width(1200)
        .default_height(740)
        .build();
    let root = gtk::Box::new(gtk::Orientation::Vertical, 0);
    let header = adw::HeaderBar::new();
    let controls = gtk::Box::new(gtk::Orientation::Horizontal, 6);
    let back = gtk::Button::from_icon_name("go-previous-symbolic");
    back.set_sensitive(false);
    let trending = gtk::Button::with_label("Trending");
    let search = gtk::SearchEntry::new();
    search.set_placeholder_text(Some("Search movies and series"));
    search.set_width_chars(28);
    controls.append(&back);
    controls.append(&trending);
    let resume = gtk::Button::with_label("Resume");
    controls.append(&resume);
    controls.append(&search);
    header.set_title_widget(Some(&controls));
    root.append(&header);
    let player = match TvPlayer::new() {
        Ok(player) => player,
        Err(error) => {
            root.append(&gtk::Label::new(Some(&error)));
            window.set_content(Some(&root));
            window.present();
            return;
        }
    };
    let split = gtk::Paned::new(gtk::Orientation::Horizontal);
    split.set_position(420);
    split.set_vexpand(true);
    let sidebar = gtk::Box::new(gtk::Orientation::Vertical, 8);
    sidebar.set_margin_top(12);
    sidebar.set_margin_bottom(12);
    sidebar.set_margin_start(12);
    sidebar.set_margin_end(12);
    let title = gtk::Label::new(Some("Kino"));
    title.add_css_class("title-2");
    title.set_wrap(true);
    sidebar.append(&title);
    let list = gtk::ListBox::new();
    list.set_selection_mode(gtk::SelectionMode::None);
    let scroll = gtk::ScrolledWindow::builder()
        .vexpand(true)
        .hscrollbar_policy(gtk::PolicyType::Never)
        .child(&list)
        .build();
    sidebar.append(&scroll);
    split.set_start_child(Some(&sidebar));
    let video = gtk::Box::new(gtk::Orientation::Vertical, 6);
    video.append(&player.area);
    let pause = gtk::Button::with_label("Play / pause");
    let fullscreen = gtk::Button::with_label("Fullscreen");
    let player_controls = gtk::Box::new(gtk::Orientation::Horizontal, 6);
    player_controls.append(&pause);
    player_controls.append(&fullscreen);
    let stop = gtk::Button::with_label("Stop");
    let rewind = gtk::Button::with_label("−10 s");
    let forward = gtk::Button::with_label("+30 s");
    player_controls.append(&stop);
    player_controls.append(&rewind);
    player_controls.append(&forward);
    let subtitles = gtk::DropDown::from_strings(&["Subtitles off"]);
    subtitles.set_sensitive(false);
    player_controls.append(&subtitles);
    video.append(&player_controls);
    let playback_status = gtk::Label::new(None);
    let subtitle_status = gtk::Label::new(None);
    subtitle_status.set_wrap(true);
    video.append(&playback_status);
    video.append(&subtitle_status);
    split.set_end_child(Some(&video));
    root.append(&split);
    let status = gtk::Label::new(Some("Starting…"));
    status.set_wrap(true);
    root.append(&status);
    window.set_content(Some(&root));

    let (send, requests) = mpsc::channel();
    let (replies, receive) = mpsc::channel();
    let pid = Arc::new(AtomicI32::new(0));
    let worker_pid = pid.clone();
    std::thread::spawn(move || {
        if let Err(error) = backend(requests, replies.clone(), worker_pid) {
            let _ = replies.send(json!({"error": error}));
        }
    });
    let ui = Rc::new(Ui {
        pages: RefCell::new(Vec::new()),
        pending: Cell::new(false),
        poll_pending: Cell::new(false),
        playback_active: Cell::new(false),
        file_loaded: Cell::new(false),
        pending_subtitle: RefCell::new(None),
        subtitle_options: RefCell::new(Value::Null),
        subtitle_error: RefCell::new(None),
        updating_subtitles: Cell::new(false),
        subtitles: subtitles.clone(),
        playback_id: Cell::new(0),
        resume_ms: Cell::new(0),
        ignore_poll: Cell::new(false),
        subtitle_status,
        playback_status,
        send,
        header: controls,
        back: back.clone(),
        list,
        title,
        status,
        player,
    });
    let weak = Rc::downgrade(&ui);
    back.connect_clicked(move |_| {
        if let Some(ui) = weak.upgrade()
            && ui.pages.borrow().len() > 1
        {
            ui.pages.borrow_mut().pop();
            ui.render();
        }
    });
    let weak = Rc::downgrade(&ui);
    trending.connect_clicked(move |_| {
        if let Some(ui) = weak.upgrade() {
            ui.request(json!({"command": "trending"}));
        }
    });
    let weak = Rc::downgrade(&ui);
    resume.connect_clicked(move |_| {
        if let Some(ui) = weak.upgrade() {
            ui.request(json!({"command": "resume"}));
        }
    });
    let weak = Rc::downgrade(&ui);
    search.connect_activate(move |entry| {
        if let Some(ui) = weak.upgrade() {
            let query = entry.text().trim().to_string();
            if !query.is_empty() {
                ui.request(json!({"command": "search", "query": query}));
            }
        }
    });
    let weak = Rc::downgrade(&ui);
    pause.connect_clicked(move |_| {
        if let Some(ui) = weak.upgrade() {
            match ui.player.toggle_pause() {
                Ok(true) => ui.status.set_text("Paused"),
                Ok(false) => ui.status.set_text("Playing"),
                Err(error) => ui.status.set_text(&error),
            }
        }
    });
    let weak = Rc::downgrade(&ui);
    subtitles.connect_selected_notify(move |dropdown| {
        if let Some(ui) = weak.upgrade()
            && !ui.updating_subtitles.get()
        {
            let selected = dropdown.selected();
            let id = if selected == 0 {
                Some("off".to_string())
            } else {
                ui.subtitle_options.borrow()[(selected - 1) as usize]["id"]
                    .as_str()
                    .map(str::to_owned)
            };
            if let Some(id) = id {
                ui.request(json!({"command": "subtitle", "key": id}));
            }
        }
    });
    let weak = Rc::downgrade(&ui);
    stop.connect_clicked(move |_| {
        if let Some(ui) = weak.upgrade() {
            ui.request(json!({"command": "stop"}));
        }
    });
    for (button, seconds) in [(rewind, -10), (forward, 30)] {
        let weak = Rc::downgrade(&ui);
        button.connect_clicked(move |_| {
            if let Some(ui) = weak.upgrade()
                && let Err(error) = ui.player.seek_relative(seconds)
            {
                ui.playback_status.set_text(&error);
            }
        });
    }
    let weak_window = window.downgrade();
    fullscreen.connect_clicked(move |_| {
        if let Some(window) = weak_window.upgrade() {
            if window.is_fullscreen() {
                window.unfullscreen();
            } else {
                window.fullscreen();
            }
        }
    });
    window.connect_close_request(move |_| {
        let child = pid.load(Ordering::Acquire);
        if child > 0 {
            // SIGTERM lets the JVM shutdown hook terminate its TorrServer child.
            unsafe { libc::kill(child, libc::SIGTERM) };
        }
        glib::Propagation::Proceed
    });
    ui.request(json!({"command": "trending"}));
    glib::timeout_add_local(Duration::from_millis(250), move || {
        while let Ok(response) = receive.try_recv() {
            ui.receive(response);
        }
        if let Some(error) = ui.player.error() {
            ui.status.set_text(&error);
        }
        for event in ui.player.events() {
            match event {
                PlaybackEvent::Loaded => {
                    ui.file_loaded.set(true);
                    if let Some(track) = ui.pending_subtitle.borrow_mut().take() {
                        ui.apply_subtitle(track.as_deref());
                    }
                    ui.playback_status.set_text("Buffering…");
                }
                PlaybackEvent::PlaybackRestart => {
                    let resume_ms = ui.resume_ms.replace(0);
                    if resume_ms > 0
                        && let Err(error) = ui.player.seek_to(resume_ms)
                    {
                        ui.playback_status.set_text(&error);
                    } else {
                        ui.playback_status
                            .set_text(if ui.player.is_paused() { "Paused" } else { "Playing" });
                    }
                }
                PlaybackEvent::Failed { message, .. } => ui.playback_status.set_text(&message),
                PlaybackEvent::Ended { .. } => {
                    ui.file_loaded.set(false);
                    ui.playback_status.set_text("Playback ended");
                }
                _ => {}
            }
        }
        ui.poll();
        glib::ControlFlow::Continue
    });
    window.present();
}

fn main() -> glib::ExitCode {
    let app = adw::Application::builder()
        .application_id("com.github.ziacik.Kino")
        .build();
    app.connect_activate(activate);
    app.run()
}
