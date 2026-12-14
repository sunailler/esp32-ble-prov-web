# 工程说明：ESP32 蓝牙配网 + 热点兜底 + 安卓 App

## 一、目录结构

```
ESP32_Provision_Web/            ESP32 固件（Arduino IDE 编译上传）
  └── ESP32_Provision_Web.ino

Android_ProvApp/                安卓原生工程（Android Studio 打开）
  ├── settings.gradle
  ├── build.gradle
  └── app/
      ├── build.gradle
      └── src/main/
          ├── AndroidManifest.xml
          ├── java/com/esp32/provapp/MainActivity.java
          └── res/layout/activity_main.xml
```

## 二、固件工作流程（ESP32_Provision_Web.ino）

1. 上电先用 Flash 里保存的凭证尝试连路由器（STA，超时 8 秒）；
2. 连上 → 直接跑内置网页服务器（80 端口），串口打印路由分配的 IP；
3. 连不上 → 同时做两件事：
   - 开启兜底 SoftAP 热点（默认名 `ESP32_AP`，密码 `12345678`）；
   - 启动 BLE 配网服务（设备名 `PROV_ESP32`，配网密码 POP `12345678`）；
4. 手机连热点后浏览器/App 打开 `http://192.168.4.1` 可看状态页；
5. 配网成功后自动切回 STA，拿到路由 IP；断线后 5 秒自动重连并保持热点兜底。

### 固件可改参数（.ino 顶部）
| 常量 | 含义 | 默认值 |
|---|---|---|
| `PROV_SERVICE_NAME` | BLE 广播名 | `PROV_ESP32` |
| `PROV_POP` | 配网密码（App 里要填一致） | `12345678` |
| `AP_SSID` | 兜底热点名 | `ESP32_AP` |
| `AP_PASS` | 兜底热点密码（≥8 位） | `12345678` |

> 依赖：ESP32 Arduino 核心自带 `WiFi / WiFiProv / WebServer`，无需第三方库。

## 三、安卓 App 功能（MainActivity.java）

1. **BLE 配网**：点“搜索蓝牙设备”，扫描名字以 `PROV_ESP32` 开头的设备并自动连接；填入目标 WiFi（2.4G）名称、密码、POP，点“开始配网”下发凭证；
2. **热点网页**：手机连上 `ESP32_AP` 热点后，点“打开热点网页”，WebView 内嵌访问 `http://192.168.4.1`，页面显示工作模式、WiFi 名、IP、联网状态；
3. **权限**：已在 Manifest 声明蓝牙扫描/连接、位置、联网、WiFi 状态权限；Android 12+ 运行时申请。

### App 依赖（app/build.gradle）
- `com.github.espressif:esp-idf-provisioning-android:lib-2.4.4`（乐鑫官方 BLE/SoftAP 配网库，JitPack）
- appcompat、webkit

## 四、编译打包步骤

### 固件
1. Arduino IDE 安装 ESP32 开发板支持包；
2. 打开 `ESP32_Provision_Web.ino`，板型选 `ESP32 Dev Module`，选 FT232 串口；
3. 上传，串口监视器 115200 查看 IP 与配网状态。

### 安卓 App
1. 用 Android Studio 打开 `Android_ProvApp` 目录，等待 Gradle 同步；
2. minSdk 21 / targetSdk 34，JDK 17；
3. 连手机（开 USB 调试）直接运行，或 `Build → APK` 打包安装。

## 五、联调注意事项

- ESP32 只支持 **2.4G** WiFi，5G 双频合一的路由需切 2.4G；
- App 配网时手机和 ESP32 通过 BLE 通信，不需要先连同一个 WiFi；
- 热点模式下 App 内嵌网页地址默认 `192.168.4.1`；若固件改了网关网段，改 MainActivity 里 `AP_DEFAULT_URL`；
- POP 必须固件和 App 填一致，否则配网握手失败；
- 若 BLE 扫描不到设备：确认板子已进入配网模式（未连上路由器）、手机蓝牙和位置开关已开、权限已授予；
- 配网成功后 ESP32 会退出 BLE 配网；下次上电若凭证有效，直接 STA 联网，不再广播 BLE。
