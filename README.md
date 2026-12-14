# esp32-ble-prov-web

ESP32 BLE 配网 + SoftAP 热点兜底 + 内置网页，配套安卓配网 App。

## 目录
- `ESP32_Provision_Web/`：ESP32 Arduino 固件（BLE 配网 / 热点兜底 / WebServer）
- `Android_ProvApp/`：安卓原生工程（BLE 扫描配网 + WebView 内嵌设备网页）

## 快速开始
1. 固件：Arduino IDE 打开 `ESP32_Provision_Web/ESP32_Provision_Web.ino`，选 ESP32 Dev Module 上传；
2. App：Android Studio 打开 `Android_ProvApp`，Gradle 同步后编译安装；
3. 联调说明见 `Android_ProvApp/README.md`。

## 默认参数
- BLE 设备名：`PROV_ESP32`，配网密码 POP：`12345678`
- 兜底热点：`ESP32_AP` / `12345678`，热点网页地址 `http://192.168.4.1`
- 仅支持 2.4G WiFi
