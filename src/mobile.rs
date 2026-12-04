use serde::de::DeserializeOwned;
use tauri::{
    plugin::{PluginApi, PluginHandle},
    AppHandle, Runtime,
};

use crate::models::*;

#[cfg(target_os = "ios")]
tauri::ios_plugin_binding!(init_plugin_iap);

pub fn init<R: Runtime, C: DeserializeOwned>(
    _app: &AppHandle<R>,
    api: PluginApi<R, C>,
) -> crate::Result<Iap<R>> {
    #[cfg(target_os = "ios")]
    let handle = api.register_ios_plugin(init_plugin_iap)?;
    #[cfg(target_os = "android")]
    let handle = api.register_android_plugin("moe.astralsight.astrobox.plugin.iap", "IapPlugin")?;

    Ok(Iap(handle))
}

/// Access to the native IAP APIs (StoreKit 2 on iOS, Google Play Billing on Android).
pub struct Iap<R: Runtime>(PluginHandle<R>);

impl<R: Runtime> Iap<R> {
    pub fn get_runtime_info(&self) -> crate::Result<IapRuntimeInfo> {
        #[cfg(target_os = "ios")]
        {
            Ok(IapRuntimeInfo {
                provider: "appstore".to_string(),
                available: true,
                installer_package: None,
            })
        }
        #[cfg(target_os = "android")]
        {
            self.0
                .run_mobile_plugin("getRuntimeInfo", ())
                .map_err(Into::into)
        }
    }

    pub fn get_products(&self, req: GetProductsRequest) -> crate::Result<GetProductsResponse> {
        self.0
            .run_mobile_plugin("getProducts", req)
            .map_err(Into::into)
    }

    pub fn purchase(&self, req: PurchaseRequest) -> crate::Result<PurchaseResponse> {
        self.0
            .run_mobile_plugin("purchase", req)
            .map_err(Into::into)
    }

    pub fn restore_purchases(&self) -> crate::Result<TransactionsResponse> {
        self.0
            .run_mobile_plugin("restorePurchases", ())
            .map_err(Into::into)
    }

    pub fn get_unfinished_transactions(&self) -> crate::Result<TransactionsResponse> {
        self.0
            .run_mobile_plugin("getUnfinishedTransactions", ())
            .map_err(Into::into)
    }

    pub fn finish_transaction(&self, req: FinishTransactionRequest) -> crate::Result<()> {
        self.0
            .run_mobile_plugin("finishTransaction", req)
            .map_err(Into::into)
    }
}
