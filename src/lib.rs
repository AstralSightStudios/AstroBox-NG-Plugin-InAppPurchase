use tauri::{
    plugin::{Builder, TauriPlugin},
    Manager, Runtime,
};

pub use models::*;

#[cfg(any(target_os = "ios", target_os = "android"))]
mod mobile;
#[cfg(not(any(target_os = "ios", target_os = "android")))]
mod stub;

mod error;
mod models;

pub use error::{Error, Result};

#[cfg(any(target_os = "ios", target_os = "android"))]
use mobile::Iap;
#[cfg(not(any(target_os = "ios", target_os = "android")))]
use stub::Iap;

pub trait IapExt<R: Runtime> {
    fn iap(&self) -> &Iap<R>;
}

impl<R: Runtime, T: Manager<R>> crate::IapExt<R> for T {
    fn iap(&self) -> &Iap<R> {
        self.state::<Iap<R>>().inner()
    }
}

/// Initializes the plugin.
pub fn init<R: Runtime>() -> TauriPlugin<R> {
    Builder::new("iap")
        .setup(|app, api| {
            #[cfg(any(target_os = "ios", target_os = "android"))]
            let iap = mobile::init(app, api)?;
            #[cfg(not(any(target_os = "ios", target_os = "android")))]
            let iap = stub::init(app, api)?;
            app.manage(iap);
            Ok(())
        })
        .build()
}
