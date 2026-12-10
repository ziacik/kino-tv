//! Native mpv rendering in GTK4's OpenGL framebuffer.
//!
//! GTK4/Wayland has no X11 window ID suitable for mpv --wid, so use libmpv's
//! render API instead. This shares mpv's HLS/HTTP behavior with the checker.

use std::cell::RefCell;
use std::ffi::{CString, c_char, c_void};
use std::rc::Rc;
use std::sync::{Arc, mpsc};
use std::time::Duration;

use gtk::glib;
use gtk::prelude::*;
use libloading::Library;
use mpv_engine::{Engine, GlRenderOptions, PlaybackEvent};


type EglGetProcAddress = unsafe extern "C" fn(*const c_char) -> *const c_void;

#[derive(Clone)]
pub struct TvPlayer {
    pub area: gtk::GLArea,
    engine: Arc<Engine>,
    renderer_error: Rc<RefCell<Option<String>>>,
}

impl TvPlayer {
    pub fn new() -> Result<Self, String> {
        let engine = Arc::new(
            Engine::video()
                .property("hwdec", "auto-safe")
                .build()
                .map_err(|err| format!("Cannot initialize libmpv: {err}"))?,
        );
        let area = gtk::GLArea::new();
        area.set_hexpand(true);
        area.set_vexpand(true);
        area.set_auto_render(false);
        let renderer_error = Rc::new(RefCell::new(None));

        let (redraw_tx, redraw_rx) = mpsc::sync_channel::<()>(1);

        {
            let engine = Arc::clone(&engine);
            let error = renderer_error.clone();
            area.connect_realize(move |area| {
                area.make_current();
                if let Some(err) = area.error() {
                    *error.borrow_mut() = Some(format!("OpenGL context: {err}"));
                    return;
                }

                if let Err(err) = attach_renderer(&engine, redraw_tx.clone()) {
                    *error.borrow_mut() = Some(err);
                } else {
                    *error.borrow_mut() = None;
                }
            });
        }

        {
            let engine = Arc::clone(&engine);
            area.connect_unrealize(move |area| {
                area.make_current();
                if area.error().is_none() && engine.has_render() {
                    // libmpv requires the *same* GL context to be current
                    // when releasing the renderer.
                    engine.detach_render();
                }
            });
        }

        {
            let engine = Arc::clone(&engine);
            let error = renderer_error.clone();
            area.connect_render(move |area, _| {
                if !engine.has_render() {
                    return glib::Propagation::Stop;
                }

                let mut fbo = 0i32;
                // GTK has bound its own framebuffer at this point.
                unsafe {
                    gl::GetIntegerv(gl::FRAMEBUFFER_BINDING, &mut fbo);
                }
                let width = area.width() * area.scale_factor();
                let height = area.height() * area.scale_factor();
                if width > 0
                    && height > 0
                    && let Err(err) = engine.render_gl(fbo, width, height, true)
                {
                    *error.borrow_mut() = Some(format!("mpv rendering: {err}"));
                }
                unsafe {
                    gl::BindFramebuffer(gl::FRAMEBUFFER, fbo as u32);
                }
                glib::Propagation::Stop
            });
        }

        {
            let area = area.clone();
            // The mpv callback runs on a decoding thread. Never call GTK
            // there: just forward a bounded notification to the main loop.
            glib::timeout_add_local(Duration::from_millis(16), move || {
                if redraw_rx.try_recv().is_ok() {
                    area.queue_render();
                }
                glib::ControlFlow::Continue
            });
        }

        Ok(Self {
            area,
            engine,
            renderer_error,
        })
    }

    pub fn load(&self, url: &str) -> Result<(), String> {
        self.engine
            .load_when_ready(url)
            .map_err(|err| format!("Cannot play stream: {err}"))
    }

    pub fn stop(&self) -> Result<(), String> {
        self.engine.command("stop", &[]).map_err(|err| err.to_string())
    }

    pub fn select_subtitle(&self, path: Option<&str>) -> Result<(), String> {
        match path {
            Some(path) => self.engine.command("sub-add", &[path, "select"]),
            None => self.engine.set_property("sid", "no"),
        }
        .map_err(|err| format!("mpv subtitles: {err}"))
    }

    pub fn progress(&self) -> Option<(i64, i64)> {
        let position = self.engine.get_property::<f64>("time-pos").ok()?;
        let duration = self.engine.get_property::<f64>("duration").ok()?;
        if !position.is_finite() || !duration.is_finite() || duration <= 0.0 {
            return None;
        }
        Some(((position.max(0.0) * 1000.0) as i64, (duration * 1000.0) as i64))
    }

    pub fn seek_relative(&self, seconds: i32) -> Result<(), String> {
        self.engine
            .command("seek", &[&seconds.to_string(), "relative"])
            .map_err(|err| err.to_string())
    }

    pub fn seek_to(&self, milliseconds: i64) -> Result<(), String> {
        self.engine
            .set_property("time-pos", milliseconds as f64 / 1000.0)
            .map_err(|err| err.to_string())
    }

    pub fn toggle_pause(&self) -> Result<bool, String> {
        let next = !self.engine.is_paused();
        self.engine
            .set_paused(next)
            .map_err(|err| format!("mpv pause: {err}"))?;
        Ok(next)
    }

    pub fn is_paused(&self) -> bool {
        self.engine.is_paused()
    }

    pub fn events(&self) -> Vec<PlaybackEvent> {
        self.engine.pump_events()
    }

    pub fn error(&self) -> Option<String> {
        self.renderer_error.borrow().clone()
    }
}

fn attach_renderer(engine: &Engine, redraw_tx: mpsc::SyncSender<()>) -> Result<(), String> {
    // libEGL.so.1 exists on Mesa and proprietary-driver EGL installations.
    // Loading it dynamically avoids requiring a separate EGL development
    // package just to build the Rust frontend.
    let egl = unsafe { Library::new("libEGL.so.1") }
        .map_err(|err| format!("Cannot load EGL for embedded mpv: {err}"))?;
    let get_proc: EglGetProcAddress = unsafe {
        *egl.get::<EglGetProcAddress>(b"eglGetProcAddress\0")
            .map_err(|err| format!("Cannot find eglGetProcAddress: {err}"))?
    };

    let resolve = move |name: &str| -> *mut c_void {
        let _keep_egl_loaded = &egl;
        let Ok(name) = CString::new(name) else {
            return std::ptr::null_mut();
        };
        unsafe { get_proc(name.as_ptr()) as *mut c_void }
    };

    gl::load_with(|name| resolve(name).cast_const());

    // SAFETY: called by GtkGLArea::realize after make_current(). Every
    // render/detach operation is likewise confined to its GTK GL callback.
    unsafe {
        engine.attach_gl_render(Box::new(resolve), GlRenderOptions::default(), move || {
            let _ = redraw_tx.try_send(());
        })
    }
    .map_err(|err| format!("Cannot attach libmpv OpenGL renderer: {err}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mpv_accepts_network_header_options_and_clearing_them() {
        let engine = Engine::headless().build().expect("libmpv initializes");
        engine
            .set_property("referrer", "https://example.org/")
            .expect("referrer option");
        engine
            .set_property("user-agent", "Kanálik")
            .expect("user agent option");
        engine
            .set_property("http-header-fields", "X-Test: stream")
            .expect("custom HTTP field");
        engine
            .set_property("http-header-fields", "")
            .expect("clear custom HTTP fields");
        engine.set_property("referrer", "").expect("clear referrer");
        engine
            .set_property("user-agent", "mpv")
            .expect("reset user agent");
    }
}
