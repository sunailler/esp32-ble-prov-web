/*
 * ESP32 配网 + 热点兜底 + 内置网页 固件
 * 流程：
 *   1. 上电先尝试连接 Flash 里保存的 WiFi（STA）；
 *   2. 连不上 → 启动 BLE 配网（手机 App / 乐鑫 EspBlufi、ESP BLE Provisioning 扫码配网）；
 *   3. 同时兜底开启 SoftAP 热点，手机连上热点即可访问内置网页；
 *   4. 配网成功后自动切回 STA，拿到路由 IP；网页始终运行在 80 端口。
 *
 * 依赖：Arduino ESP32 核心自带 WiFi / WiFiProv / WebServer，无需第三方库。
 * 注意：ESP32 只支持 2.4G WiFi。
 */

#include <WiFi.h>
#include <WiFiProv.h>
#include <WebServer.h>

// 兼容新旧 ESP32 核心：新版核心常量前缀为 NETWORK_PROV_*，旧版为 WIFI_PROV_*
#ifndef NETWORK_PROV_SCHEME_BLE
#define NETWORK_PROV_SCHEME_BLE            WIFI_PROV_SCHEME_BLE
#define NETWORK_PROV_SCHEME_HANDLER_FREE_BTDM WIFI_PROV_SCHEME_HANDLER_FREE_BTDM
#define NETWORK_PROV_SECURITY_1             WIFI_PROV_SECURITY_1
#endif

// ==================== 配网设备标识 ====================
const char* PROV_SERVICE_NAME = "PROV_ESP32";  // BLE 设备名（App 里按这个搜）
const char* PROV_POP          = "12345678";    // 配网密码（Proof of Possession），App 里要填一致
const char* AP_SSID           = "ESP32_AP";    // 兜底热点名
const char* AP_PASS           = "12345678";    // 兜底热点密码（至少 8 位）

WebServer server(80);

// 运行状态标志
volatile bool wifiConnected   = false;   // 是否已连上路由器
volatile bool provDone        = false;   // 配网流程是否结束
volatile bool apStarted       = false;
String        currentIP       = "-";
String        currentSSID     = "-";

// ==================== 网页 ====================
const char INDEX_HTML[] PROGMEM = R"HTML(
<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>ESP32 设备状态</title>
  <style>
    * { margin:0; padding:0; box-sizing:border-box; }
    body { font-family:"Microsoft YaHei",Arial,sans-serif;
      background:linear-gradient(135deg,#1e3c72,#2a5298); min-height:100vh;
      display:flex; align-items:center; justify-content:center; color:#fff; }
    .card { background:rgba(255,255,255,.12); border:1px solid rgba(255,255,255,.25);
      border-radius:16px; padding:32px 40px; width:min(92vw,420px); box-shadow:0 10px 30px rgba(0,0,0,.3); }
    h1 { font-size:22px; margin-bottom:18px; }
    .row { display:flex; justify-content:space-between; padding:10px 0; border-bottom:1px dashed rgba(255,255,255,.25); font-size:15px; }
    .row b { color:#ffd966; }
    .tag { display:inline-block; padding:3px 10px; border-radius:10px; font-size:13px; }
    .ok { background:#2e7d32; }
    .wait { background:#c77700; }
    .btn { display:block; margin-top:22px; text-align:center; padding:11px; background:#ffd966;
      color:#222; border-radius:8px; text-decoration:none; font-weight:bold; }
  </style>
</head>
<body>
  <div class="card">
    <h1>ESP32 设备状态</h1>
    <div class="row"><span>工作模式</span><b>@@MODE@@</b></div>
    <div class="row"><span>WiFi 名称</span><b>@@SSID@@</b></div>
    <div class="row"><span>IP 地址</span><b>@@IP@@</b></div>
    <div class="row"><span>联网状态</span><span class="tag @@TAG@@">@@STATUS@@</span></div>
    <a class="btn" href="/">刷新页面</a>
  </div>
</body>
</html>
)HTML";

void startAP() {
  if (apStarted) return;
  WiFi.softAP(AP_SSID, AP_PASS);
  delay(300);
  apStarted = true;
  Serial.print("热点已开启：");
  Serial.print(AP_SSID);
  Serial.print("  IP：");
  Serial.println(WiFi.softAPIP());
}

void handleRoot() {
  String html = INDEX_HTML;
  String mode = wifiConnected ? "STA（已连路由器）" : "SoftAP（热点兜底）";
  String tag  = wifiConnected ? "ok" : "wait";
  String status = wifiConnected ? "已联网" : "未联网 / 配网中";
  html.replace("@@MODE@@",  mode);
  html.replace("@@SSID@@",  currentSSID);
  html.replace("@@IP@@",    currentIP);
  html.replace("@@TAG@@",   tag);
  html.replace("@@STATUS@@",status);
  server.send(200, "text/html; charset=utf-8", html);
}

// 供 App 轮询的状态 JSON
void handleStatus() {
  String json = "{";
  json += "\"connected\":" + String(wifiConnected ? "true" : "false") + ",";
  json += "\"mode\":\"" + String(wifiConnected ? "sta" : "ap") + ",";
  json += "\"ssid\":\"" + currentSSID + "\",";
  json += "\"ip\":\"" + currentIP + "\",";
  json += "\"prov_done\":" + String(provDone ? "true" : "false");
  json += "}";
  server.send(200, "application/json; charset=utf-8", json);
}

// ==================== 配网事件回调 ====================
void SysProvEvent(arduino_event_t *sys_event) {
  switch (sys_event->event_id) {
    case ARDUINO_EVENT_WIFI_STA_GOT_IP:
      wifiConnected = true;
      currentIP = IPAddress(sys_event->event_info.got_ip.ip_info.ip.addr).toString();
      currentSSID = WiFi.SSID();
      Serial.print("\n已联网，IP：");
      Serial.println(currentIP);
      break;
    case ARDUINO_EVENT_WIFI_STA_DISCONNECTED:
      wifiConnected = false;
      currentIP = WiFi.softAPIP().toString();
      Serial.println("\nWiFi 断开，等待重连 / 配网...");
      break;
    case ARDUINO_EVENT_PROV_START:
      Serial.println("\n配网已启动：请用手机 App 搜索 " + String(PROV_SERVICE_NAME));
      break;
    case ARDUINO_EVENT_PROV_CRED_RECV: {
      String ssid = (const char*)sys_event->event_info.prov_cred_recv.ssid;
      String pass = (const char*)sys_event->event_info.prov_cred_recv.password;
      currentSSID = ssid;
      Serial.print("\n收到 WiFi："); Serial.println(ssid);
      break;
    }
    case ARDUINO_EVENT_PROV_CRED_SUCCESS:
      provDone = true;
      Serial.println("\n配网成功！");
      break;
    case ARDUINO_EVENT_PROV_CRED_FAIL:
      Serial.println("\n配网失败：密码错误或找不到该 AP");
      break;
    case ARDUINO_EVENT_PROV_END:
      Serial.println("\n配网流程结束");
      break;
    default:
      break;
  }
}

void setup() {
  Serial.begin(115200);
  delay(100);

  WiFi.onEvent(SysProvEvent);
  WiFi.mode(WIFI_STA);

  // 先用已保存的凭证尝试连接（带超时）
  Serial.println("尝试连接已保存的 WiFi...");
  WiFi.begin();
  uint32_t t0 = millis();
  while (WiFi.status() != WL_CONNECTED && millis() - t0 < 8000) {
    delay(300);
    Serial.print(".");
  }

  if (WiFi.status() == WL_CONNECTED) {
    wifiConnected = true;
    currentIP = WiFi.localIP().toString();
    currentSSID = WiFi.SSID();
    Serial.print("\n启动成功，IP："); Serial.println(currentIP);
  } else {
    // 连不上 → 开兜底热点 + 启动 BLE 配网
    Serial.println("\n未连上路由器，开启热点并进入 BLE 配网模式");
    startAP();
    currentIP = WiFi.softAPIP().toString();

    uint8_t uuid[16] = {0xb4,0xdf,0x5a,0x1c,0x3f,0x6b,0xf4,0xbf,
                        0xea,0x4a,0x82,0x03,0x04,0x90,0x1a,0x02};
    WiFiProv.beginProvision(
      NETWORK_PROV_SCHEME_BLE,
      NETWORK_PROV_SCHEME_HANDLER_FREE_BTDM,
      NETWORK_PROV_SECURITY_1,
      PROV_POP,
      PROV_SERVICE_NAME,
      NULL,
      uuid,
      false            // true = 每次清空已保存凭证；false = 保留
    );
  }

  // 网页路由
  server.on("/", handleRoot);
  server.on("/status", handleStatus);
  server.onNotFound([]() { server.send(404, "text/plain; charset=utf-8", "404"); });
  server.begin();
  Serial.println("网页服务器已启动（端口 80）");
}

void loop() {
  server.handleClient();

  // STA 模式下断线自动重连；配网完成后仍掉线则保持热点兜底
  if (!wifiConnected && WiFi.status() != WL_CONNECTED) {
    static uint32_t last = 0;
    if (millis() - last > 5000) {
      last = millis();
      startAP();
      WiFi.begin();   // 用已保存凭证继续尝试
    }
  }
}
