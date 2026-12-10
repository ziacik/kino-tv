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
    send: mpsc::Sender<Value>,
    header: gtk::Box,
    back: gtk::Button,
    list: gtk::ListBox,
    title: gtk::Label,
    status: gtk::Label,
    player: TvPlayer,
}

impl Ui {
    fn request(&self, value: Value) {
        if self.pending.get() {
            return;
        }
        if self.send.send(value).is_err() {
            self.status.set_text("Backend is unavailable");
            return;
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

    fn receive(self: &Rc<Self>, reply: Value) {
        self.pending.set(false);
        self.header.set_sensitive(true);
        self.list.set_sensitive(true);
        if let Some(error) = reply["error"].as_str() {
            self.status.set_text(error);
        } else if let Some(url) = reply["stream"].as_str() {
            match self.player.load(url) {
                Ok(()) => self.status.set_text("Buffering…"),
                Err(error) => self.status.set_text(&error),
            }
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
    video.append(&player_controls);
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
        if let Some(ui) = weak.upgrade() {
            if ui.pages.borrow().len() > 1 {
                ui.pages.borrow_mut().pop();
                ui.render();
            }
        }
    });
    let weak = Rc::downgrade(&ui);
    trending.connect_clicked(move |_| {
        if let Some(ui) = weak.upgrade() {
            ui.request(json!({"command": "trending"}));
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
    glib::timeout_add_local(Duration::from_millis(100), move || {
        while let Ok(response) = receive.try_recv() {
            ui.receive(response);
        }
        if let Some(error) = ui.player.error() {
            ui.status.set_text(&error);
        }
        for event in ui.player.events() {
            match event {
                PlaybackEvent::Loaded => ui.status.set_text("Buffering…"),
                PlaybackEvent::PlaybackRestart => ui.status.set_text(
                    if ui.player.is_paused() { "Paused" } else { "Playing" },
                ),
                PlaybackEvent::Failed { message, .. } => ui.status.set_text(&message),
                PlaybackEvent::Ended { .. } => ui.status.set_text("Playback ended"),
                _ => {}
            }
        }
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
