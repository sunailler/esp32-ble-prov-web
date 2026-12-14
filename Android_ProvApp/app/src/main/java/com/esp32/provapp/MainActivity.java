package com.esp32.provapp;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.ScanResult;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

import com.espressif.provisioning.ESPConstants;
import com.espressif.provisioning.ESPDevice;
import com.espressif.provisioning.ESPProvisionManager;
import com.espressif.provisioning.listeners.BleScanListener;
import com.espressif.provisioning.listeners.ProvisionListener;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.List;

/**
 * 主界面（适配 esp-idf-provisioning-android lib-2.4.4）
 * 1. BLE 扫描 PROV_ESP32 设备并连接；
 * 2. 填 WiFi 名称/密码/POP 后下发配网；
 * 3. 连上 ESP32_AP 热点后，WebView 内嵌访问设备网页。
 */
public class MainActivity extends AppCompatActivity {

    private static final String TARGET_PREFIX = "PROV_ESP32";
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

    @Override
    public void onStart() {
        super.onStart();
        if (!EventBus.getDefault().isRegistered(this)) {
            EventBus.getDefault().register(this);
        }
    }

    @Override
    public void onStop() {
        EventBus.getDefault().unregister(this);
        super.onStop();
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

        provManager.searchBleEspDevices(new BleScanListener() {
            @Override
            public void scanStartFailed() {
                runOnUiThread(() -> tvStatus.setText("状态：蓝牙扫描启动失败"));
            }

            @Override
            public void onPeripheralFound(BluetoothDevice device, ScanResult result) {
                String name = device.getName();
                if (name != null && name.startsWith(TARGET_PREFIX)) {
                    foundDevices.add(device);
                    runOnUiThread(() -> tvStatus.setText(
                            "状态：发现设备 " + name + "，共 " + foundDevices.size() + " 台"));
                }
            }

            @Override
            public void scanCompleted() {
                runOnUiThread(() -> {
                    if (foundDevices.isEmpty()) {
                        tvStatus.setText("状态：未发现 " + TARGET_PREFIX + " 设备，请确认板子处于配网模式");
                    } else {
                        tvStatus.setText("状态：扫描结束，连接第一台");
                        connectDevice(foundDevices.get(0));
                    }
                });
            }

            @Override
            public void onFailure(Exception e) {
                runOnUiThread(() -> tvStatus.setText("状态：扫描失败 " + e.getMessage()));
            }
        });
    }

    // ---------------- 连接设备 ----------------
    @SuppressLint("MissingPermission")
    private void connectDevice(BluetoothDevice device) {
        ESPProvisionManager provManager = ESPProvisionManager.getInstance(getApplicationContext());
        espDevice = provManager.createESPDevice(
                ESPConstants.TransportType.TRANSPORT_BLE,
                ESPConstants.SecurityType.SECURITY_1);

        String pop = etPop.getText().toString().trim();
        if (!TextUtils.isEmpty(pop)) espDevice.setProofOfPossession(pop);

        // 第三参为设备名（可空）；连接结果通过 EventBus 的 DeviceConnectionEvent 回调
        espDevice.connectBLEDevice(device, null);
        tvStatus.setText("状态：BLE 连接中...");
    }

    // EventBus 接收设备连接事件
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onDeviceConnectionEvent(com.espressif.provisioning.DeviceConnectionEvent event) {
        switch (event.getEventType()) {
            case ESPConstants.EVENT_DEVICE_CONNECTED:
                tvStatus.setText("状态：BLE 已连接，填 WiFi 后点开始配网");
                break;
            case ESPConstants.EVENT_DEVICE_CONNECTION_FAILED:
                tvStatus.setText("状态：BLE 连接失败");
                break;
            case ESPConstants.EVENT_DEVICE_DISCONNECTED:
                tvStatus.setText("状态：BLE 已断开");
                break;
            default:
                break;
        }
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
            public void createSessionFailed(Exception e) {
                runOnUiThread(() -> tvStatus.setText("状态：会话建立失败 " + e.getMessage()));
            }

            @Override
            public void wifiConfigSent() {
                runOnUiThread(() -> tvStatus.setText("状态：WiFi 配置已发送"));
            }

            @Override
            public void wifiConfigFailed(Exception e) {
                runOnUiThread(() -> tvStatus.setText("状态：WiFi 配置失败 " + e.getMessage()));
            }

            @Override
            public void wifiConfigApplied() {
                runOnUiThread(() -> tvStatus.setText("状态：WiFi 配置已应用，板子联网中..."));
            }

            @Override
            public void wifiConfigApplyFailed(Exception e) {
                runOnUiThread(() -> tvStatus.setText("状态：联网失败 " + e.getMessage()));
            }

            @Override
            public void provisioningFailedFromDevice(ESPConstants.ProvisionFailureReason reason) {
                runOnUiThread(() -> tvStatus.setText("状态：设备拒绝配网 " + reason));
            }

            @Override
            public void deviceProvisioningSuccess() {
                runOnUiThread(() -> {
                    tvStatus.setText("状态：配网成功，板子正在连接路由器");
                    webView.loadUrl(AP_DEFAULT_URL);
                });
            }

            @Override
            public void onProvisioningFailed(Exception e) {
                runOnUiThread(() -> tvStatus.setText("状态：配网失败 " + e.getMessage()));
            }
        });
    }

    // ---------------- 热点网页 ----------------
    private void openApPage() {
        toast("请先在系统 WiFi 里连上 ESP32_AP 热点");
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
