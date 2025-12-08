package com.example.antitheft;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;
import android.view.Window;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.UUID;

public class MainActivity extends AppCompatActivity {

    private static final UUID SERVICE_UUID = UUID.fromString("0000b81d-0000-1000-8000-00805f9b34fb");
    private static final int RSSI_THRESHOLD = -70;

    private TextView statusText, rssiText;
    private Button btnAdvertise, btnMonitor, btnStop;
    private RecyclerView deviceListRecyclerView;

    private BluetoothAdapter bluetoothAdapter;
    private BluetoothLeAdvertiser bluetoothAdvertiser;
    private BluetoothLeScanner bluetoothScanner;
    private BluetoothGatt bluetoothGatt;

    private ArrayList<BluetoothDevice> scannedDevices = new ArrayList<>();
    private DeviceAdapter deviceAdapter;

    private Handler rssiHandler = new Handler(Looper.getMainLooper());
    private boolean isScanning = false;
    private boolean isConnected = false;
    private ToneGenerator toneGenerator;

    private static final String[] ANDROID_12_PERMISSIONS = {
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.ACCESS_FINE_LOCATION
    };

    private static final String[] OLDER_PERMISSIONS = {
            Manifest.permission.BLUETOOTH,
            Manifest.permission.BLUETOOTH_ADMIN,
            Manifest.permission.ACCESS_FINE_LOCATION
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.statusText);
        rssiText = findViewById(R.id.rssiText);
        btnAdvertise = findViewById(R.id.btnAdvertise);
        btnMonitor = findViewById(R.id.btnMonitor);
        btnStop = findViewById(R.id.btnStop);
        deviceListRecyclerView = findViewById(R.id.deviceList);

        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        bluetoothAdapter = bluetoothManager.getAdapter();
        toneGenerator = new ToneGenerator(AudioManager.STREAM_ALARM, 100);

        setupRecyclerView();
        checkPermissions();

        btnAdvertise.setOnClickListener(v -> {
            if (hasPermissions()) {
                startAdvertising();
                updateUI("Advertising", true);
            }
        });

        btnMonitor.setOnClickListener(v -> {
            if (hasPermissions()) {
                startScanning();
                updateUI("Scanning", true);
            }
        });

        btnStop.setOnClickListener(v -> {
            stopAllOperations();
            updateUI("Idle", false);
        });
    }

    private void setupRecyclerView() {
        deviceAdapter = new DeviceAdapter(scannedDevices, device -> {
            connectToDevice(device);
        });
        deviceListRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        deviceListRecyclerView.setAdapter(deviceAdapter);
    }

    @SuppressLint("MissingPermission")
    private void startAdvertising() {
        bluetoothAdvertiser = bluetoothAdapter.getBluetoothLeAdvertiser();
        if (bluetoothAdvertiser == null) {
            log("Device does not support BLE Advertising");
            return;
        }

        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .build();

        AdvertiseData data = new AdvertiseData.Builder()
                .setIncludeDeviceName(true)
                .addServiceUuid(new ParcelUuid(SERVICE_UUID))
                .build();

        bluetoothAdvertiser.startAdvertising(settings, data, advertiseCallback);
        log("Advertising Started");
    }

    private final AdvertiseCallback advertiseCallback = new AdvertiseCallback() {
        @Override
        public void onStartSuccess(AdvertiseSettings settingsInEffect) {
            super.onStartSuccess(settingsInEffect);
            log("Advertising Active");
        }

        @Override
        public void onStartFailure(int errorCode) {
            super.onStartFailure(errorCode);
            log("Advertising Failed: " + errorCode);
        }
    };

    @SuppressLint("MissingPermission")
    private void startScanning() {
        bluetoothScanner = bluetoothAdapter.getBluetoothLeScanner();

        scannedDevices.clear();
        deviceAdapter.notifyDataSetChanged();

        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();

        bluetoothScanner.startScan(null, settings, scanCallback);
        isScanning = true;
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @SuppressLint("MissingPermission")
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            super.onScanResult(callbackType, result);
            BluetoothDevice device = result.getDevice();

            if (device.getName() == null) return;

            boolean isDuplicate = false;
            for (BluetoothDevice d : scannedDevices) {
                if (d.getAddress().equals(device.getAddress())) {
                    isDuplicate = true;
                    break;
                }
            }

            if (!isDuplicate) {
                scannedDevices.add(device);
                deviceAdapter.notifyItemInserted(scannedDevices.size() - 1);
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            super.onScanFailed(errorCode);
            log("Scan Failed: " + errorCode);
        }
    };

    @SuppressLint("MissingPermission")
    private void connectToDevice(BluetoothDevice device) {
        if (isScanning && bluetoothScanner != null) {
            bluetoothScanner.stopScan(scanCallback);
            isScanning = false;
        }

        log("Connecting to " + device.getName());
        statusText.setText("Connecting to " + device.getName());

        bluetoothGatt = device.connectGatt(MainActivity.this, false, gattCallback);
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                isConnected = true;
                runOnUiThread(() -> {
                    statusText.setText("Connected to " + gatt.getDevice().getName());
                    scannedDevices.clear();
                    deviceAdapter.notifyDataSetChanged();
                });

                startRssiPolling();

            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                isConnected = false;
                runOnUiThread(() -> {
                    statusText.setText("Disconnected");
                    triggerAlert("Connection Lost!");
                });
            }
        }

        @Override
        public void onReadRemoteRssi(BluetoothGatt gatt, int rssi, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                runOnUiThread(() -> {
                    rssiText.setText(rssi + " dBm");
                    if (rssi < RSSI_THRESHOLD) {
                        triggerAlert("Theft Alert! Distance Exceeded");
                    }
                });
            }
        }
    };

    private final Runnable rssiRunnable = new Runnable() {
        @SuppressLint("MissingPermission")
        @Override
        public void run() {
            if (isConnected && bluetoothGatt != null) {
                bluetoothGatt.readRemoteRssi();
                rssiHandler.postDelayed(this, 1000);
            }
        }
    };

    private void startRssiPolling() {
        rssiHandler.post(rssiRunnable);
    }

    private void triggerAlert(String message) {
        statusText.setText(message);
        toneGenerator.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 500);
    }

    @SuppressLint("MissingPermission")
    private void stopAllOperations() {
        rssiHandler.removeCallbacks(rssiRunnable);

        if (bluetoothAdvertiser != null) {
            bluetoothAdvertiser.stopAdvertising(advertiseCallback);
        }
        if (bluetoothScanner != null && isScanning) {
            bluetoothScanner.stopScan(scanCallback);
            isScanning = false;
        }
        if (bluetoothGatt != null) {
            bluetoothGatt.disconnect();
            bluetoothGatt.close();
            bluetoothGatt = null;
        }
        isConnected = false;
        rssiText.setText("-- dBm");

        scannedDevices.clear();
        deviceAdapter.notifyDataSetChanged();
    }

    private void updateUI(String status, boolean active) {
        statusText.setText(status);
        btnAdvertise.setEnabled(!active);
        btnMonitor.setEnabled(!active);
        btnStop.setEnabled(active);
    }

    private void log(String msg) {
        Log.d("AntiTheft", msg);
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show());
    }

    private boolean hasPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                    ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                    ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
        } else {
            return ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        }
    }

    private void checkPermissions() {
        String[] permissions = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? ANDROID_12_PERMISSIONS : OLDER_PERMISSIONS;
        if (!hasPermissions()) {
            ActivityCompat.requestPermissions(this, permissions, 1);
        }
    }
}