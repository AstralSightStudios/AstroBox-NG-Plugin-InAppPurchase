use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IapRuntimeInfo {
    /// "appstore" | "playstore" | "none"
    pub provider: String,
    /// 当前安装渠道是否支持该原生商店内购
    pub available: bool,
    /// Android 安装来源包名（如 "com.android.vending"），非 Android 为 None
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub installer_package: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GetProductsRequest {
    pub product_ids: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IapProduct {
    pub id: String,
    pub display_name: String,
    pub description: String,
    /// 已本地化的价格字符串，UI 直接展示
    pub display_price: String,
    pub price: f64,
    pub currency_code: Option<String>,
    /// ISO8601 周期，如 P1M / P1Y
    pub subscription_period: Option<String>,
    /// Google Play 订阅 offerToken（Android 专用）
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub offer_token: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GetProductsResponse {
    pub products: Vec<IapProduct>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PurchaseRequest {
    pub product_id: String,
    /// Google Play 订阅 offerToken（可选；不传则由插件按 product_id 自动选取默认 offer）
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub offer_token: Option<String>,
    /// Google Play obfuscatedAccountId（可选）
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub obfuscated_account_id: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IapTransaction {
    pub transaction_id: String,
    pub original_transaction_id: String,
    pub product_id: String,
    pub expires_date_ms: Option<i64>,
    /// Google Play purchaseToken（Android 专用，服务端验单与本地确认必填）
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub purchase_token: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PurchaseResponse {
    /// success | cancelled | pending
    pub status: String,
    pub transaction: Option<IapTransaction>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TransactionsResponse {
    pub transactions: Vec<IapTransaction>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FinishTransactionRequest {
    pub transaction_id: String,
    /// Google Play purchaseToken（可选；不传时 Android 会按 transaction_id 反查）
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub purchase_token: Option<String>,
}
