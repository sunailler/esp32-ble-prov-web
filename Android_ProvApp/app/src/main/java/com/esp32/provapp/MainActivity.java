package com.esp32.provapp;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

import com.espressif.provisioning.ESPDevice;
import com.espressif.provisioning.ESPProvisionManager;
import com.espressif.provisioning.WiFiScanListener;
import com.espressif.provisioning.listeners.BleScanListener;
import com.espressif.provisioning.listeners.ProvisionListener;

import java.util.ArrayList;
import java.util.List;

/**
 * 主界面：
 * 1. BLE 扫描 ESP32 配网设备（设备名 PROV_ESP32），填入 WiFi 名称/密码后下发配网；
 * 2. 热点模式：手机连上 ESP32 热点后，点“打开热点网页”，WebView 内嵌访问设备网页；
 * 3. 状态文本实时显示连接结果 / IP。
 *
 * 配网协议走乐鑫官方 provisioning 库，与固件 WiFiProv.beginProvision(...) 对应。
 */
public class MainActivity extends AppCompatActivity {

    private static final String TARGET_PREFIX = "PROV_ESP32"; // 与固件 service_name 一致
    // 热点模式下 ESP32 默认网关地址（softAP 常用 192.168.4.1）
    private static final String AP_DEFAULT_URL = "http://192.168.4.1/";

    private TextView tvStatus;
    private EditText etSsid, etPass, etPop;
    private Button btnScan, btnProvision, btnOpenAp;
    private WebView webView;

    private ESPDevice espDevice;
    private final List<BluetoothDevice> foundDevices = new ArrayList<>();

    private static final int REQ_PERM = 100;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvStatus  = findViewById(R.id.tvStatus);
        etSsid    = findViewById(R.id.etSsid);
        etPass    = findViewById(R.id.etPass);
        etPop     = findViewById(R.id.etPop);
        btnScan   = findViewById(R.id.btnScan);
        btnProvision = findViewById(R.id.btnProvision);
        btnOpenAp = findViewById(R.id.btnOpenAp);
        webView   = findViewById(R.id.webView);

        initWebView();
        checkPermissions();

        btnScan.setOnClickListener(v -> startBleScan());
        btnProvision.setOnClickListener(v -> doProvision());
        btnOpenAp.setOnClickListener(v -> openApPage());
    }

    private void initWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        webView.loadUrl("about:blank");
    }

    // ---------------- 权限 ----------------
    private void checkPermissions() {
        List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_SCAN);
            perms.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            perms.add(Manifest.permission.BLUETOOTH);
            perms.add(Manifest.permission.BLUETOOTH_ADMIN);
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        ActivityCompat.requestPermissions(this, perms.toArray(new String[0]), REQ_PERM);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM) {
            boolean ok = true;
            for (int r : grantResults) ok = ok && r == PackageManager.PERMISSION_GRANTED;
            if (!ok) toast("请授予蓝牙/位置权限后再配网");
        }
    }

    // ---------------- BLE 扫描 ----------------
    @SuppressLint("MissingPermission")
    private void startBleScan() {
        foundDevices.clear();
        tvStatus.setText("状态：正在扫描蓝牙设备...");
        ESPProvisionManager provManager = ESPProvisionManager.getInstance(getApplicationContext());

        provManager.searchEspBleDevices(new BleScanListener() {
            @Override
            public void onScanStart() {
                runOnUiThread(() -> tvStatus.setText("状态：扫描中..."));
            }

            @Override
            public void onPeripheralFound(BluetoothDevice device, int rssi) {
                String name = device.getName();
                if (name != null && name.startsWith(TARGET_PREFIX)) {
                    foundDevices.add(device);
                    runOnUiThread(() -> tvStatus.setText(
                            "状态：发现设备 " + name + "（" + rssi + " dBm），共 " + foundDevices.size() + " 台"));
                }
            }

            @Override
            public void onScanStop() {
                runOnUiThread(() -> {
                    if (foundDevices.isEmpty()) {
                        tvStatus.setText("状态：未发现 " + TARGET_PREFIX + " 设备，请确认板子处于配网模式");
                    } else {
                        tvStatus.setText("状态：扫描结束，选中第一台进行连接");
                        connectDevice(foundDevices.get(0));
                    }
                });
            }

            @Override
            public void onScanFailure(Exception e) {
                runOnUiThread(() -> tvStatus.setText("状态：扫描失败 " + e.getMessage()));
            }
        });
    }

    // ---------------- 连接设备 ----------------
    @SuppressLint("MissingPermission")
    private void connectDevice(BluetoothDevice device) {
        ESPProvisionManager provManager = ESPProvisionManager.getInstance(getApplicationContext());
        // 传输方式 BLE，安全版本 1（与固件 WIFI_PROV_SECURITY_1 对应）
        espDevice = provManager.createESPDevice(ESPDevice.TransportType.BLE, ESPDevice.SecurityType.SECURITY_1);
        espDevice.connectBLEDevice(device, new com.espressif.provisioning.listeners.ConnectionListener() {
            @Override
            public void onConnected() {
                runOnUiThread(() -> {
                    String pop = etPop.getText().toString().trim();
                    if (!TextUtils.isEmpty(pop)) espDevice.setProofOfPossession(pop);
                    tvStatus.setText("状态：BLE 已连接，可填 WiFi 后点开始配网");
                });
            }

            @Override
            public void onDisconnected(Exception e) {
                runOnUiThread(() -> tvStatus.setText("状态：BLE 断开 " + (e == null ? "" : e.getMessage())));
            }

            @Override
            public void onConnectionFailure(Exception e) {
                runOnUiThread(() -> tvStatus.setText("状态：连接失败 " + e.getMessage()));
            }
        });
    }

    // ---------------- 下发配网 ----------------
    private void doProvision() {
        if (espDevice == null) {
            toast("请先搜索并连接蓝牙设备");
            return;
        }
        String ssid = etSsid.getText().toString().trim();
        String pass = etPass.getText().toString().trim();
        if (TextUtils.isEmpty(ssid)) { toast("请填 WiFi 名称"); return; }

        tvStatus.setText("状态：正在下发 WiFi 凭证...");
        espDevice.provision(ssid, pass, new ProvisionListener() {
            @Override
            public void onProvisioningSuccess() {
                runOnUiThread(() -> {
                    tvStatus.setText("状态：配网成功，板子正在连接路由器");
                    // 配网成功后拉取设备状态页
                    loadDeviceStatus();
                });
            }

            @Override
            public void onProvisioningFailed(Exception e) {
                runOnUiThread(() -> tvStatus.setText("状态：配网失败 " + e.getMessage()));
            }

            @Override
            public void onWiFiConfigApplied() {
                runOnUiThread(() -> tvStatus.setText("状态：WiFi 配置已下发，等待联网..."));
            }

            @Override
            public void onWiFiConfigApplyFailed(Exception e) {
                runOnUiThread(() -> tvStatus.setText("状态：WiFi 配置失败 " + e.getMessage()));
            }
        });
    }

    // ---------------- 热点网页 ----------------
    private void openApPage() {
        toast("请先在系统 WiFi 里连上 ESP32_AP 热点");
        webView.loadUrl(AP_DEFAULT_URL);
    }

    /** 配网成功后访问 /status 拉取状态（STA 模式下用路由分配的 IP，这里先加载默认页） */
    private void loadDeviceStatus() {
        webView.loadUrl(AP_DEFAULT_URL);
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
