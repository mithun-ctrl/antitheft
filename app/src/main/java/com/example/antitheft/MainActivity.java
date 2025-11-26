package com.example.antitheft;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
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
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class MainActivity extends AppCompatActivity {

    // Unique Identifier for this specific app so X only connects to Y
    private static final UUID SERVICE_UUID = UUID.fromString("0000b81d-0000-1000-8000-00805f9b34fb");

    // RSSI Threshold: -90 is weak (far away), -40 is strong (close)
    private static final int RSSI_THRESHOLD = -90;

    private TextView statusText, rssiText;
    private Button btnAdvertise, btnMonitor, btnStop;

    private BluetoothAdapter bluetoothAdapter;
    private BluetoothLeAdvertiser bluetoothAdvertiser;
    private BluetoothLeScanner bluetoothScanner;
    private BluetoothGatt bluetoothGatt;

    private Handler rssiHandler = new Handler(Looper.getMainLooper());
    private boolean isScanning = false;
    private boolean isConnected = false;
    private ToneGenerator toneGenerator;

    // Permissions needed based on Android version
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

        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        bluetoothAdapter = bluetoothManager.getAdapter();
        toneGenerator = new ToneGenerator(AudioManager.STREAM_ALARM, 100);

        checkPermissions();

        // --- BUTTON LISTENERS ---

        // Device Y: Advertiser
        btnAdvertise.setOnClickListener(v -> {
            if (hasPermissions()) {
                startAdvertising();
                updateUI("Advertising Mode", true);
            }
        });

        // Device X: Monitor
        btnMonitor.setOnClickListener(v -> {
            if (hasPermissions()) {
                startMonitoring();
                updateUI("Scanning for Device Y...", true);
            }
        });

        btnStop.setOnClickListener(v -> {
            stopAllOperations();
            updateUI("Stopped", false);
        });
    }

    // --- MODE 1: ADVERTISING (Device Y) ---

    @SuppressLint("MissingPermission")
    private void startAdvertising() {
        bluetoothAdvertiser = bluetoothAdapter.getBluetoothLeAdvertiser();
        if (bluetoothAdvertiser == null) {
            log("Device does not support BLE Advertising");
            return;
        }

        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY) // High power, low latency
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .build();

        AdvertiseData data = new AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceUuid(new ParcelUuid(SERVICE_UUID)) // Broadcast our unique ID
                .build();

        bluetoothAdvertiser.startAdvertising(settings, data, advertiseCallback);
        log("Advertising Started...");
    }

    private final AdvertiseCallback advertiseCallback = new AdvertiseCallback() {
        @Override
        public void onStartSuccess(AdvertiseSettings settingsInEffect) {
            super.onStartSuccess(settingsInEffect);
            log("Advertising successfully started.");
        }

        @Override
        public void onStartFailure(int errorCode) {
            super.onStartFailure(errorCode);
            log("Advertising failed: " + errorCode);
        }
    };

    // --- MODE 2: MONITORING (Device X) ---

    @SuppressLint("MissingPermission")
    private void startMonitoring() {
        bluetoothScanner = bluetoothAdapter.getBluetoothLeScanner();

        // Scan only for devices with our specific SERVICE_UUID
        List<ScanFilter> filters = new ArrayList<>();
        filters.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE_UUID)).build());

        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();

        bluetoothScanner.startScan(filters, settings, scanCallback);
        isScanning = true;
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @SuppressLint("MissingPermission")
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            super.onScanResult(callbackType, result);

            BluetoothDevice device = result.getDevice();
            log("Device Found! Connecting to " + device.getAddress());

            // Stop scanning once found to save battery and focus on connection
            if (isScanning) {
                bluetoothScanner.stopScan(scanCallback);
                isScanning = false;
            }

            // Connect to the device
            bluetoothGatt = device.connectGatt(MainActivity.this, false, gattCallback);
        }

        @Override
        public void onScanFailed(int errorCode) {
            super.onScanFailed(errorCode);
            log("Scan failed: " + errorCode);
        }
    };

    // --- GATT CONNECTION & RSSI LOGIC ---

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                isConnected = true;
                runOnUiThread(() -> statusText.setText("Connected to Device Y"));

                // Start the RSSI polling loop
                startRssiPolling();

            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                isConnected = false;
                runOnUiThread(() -> {
                    statusText.setText("Disconnected!");
                    triggerAlert("CONNECTION LOST!");
                });
            }
        }

        @Override
        public void onReadRemoteRssi(BluetoothGatt gatt, int rssi, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                runOnUiThread(() -> {
                    rssiText.setText("Signal Strength: " + rssi + " dBm");

                    if (rssi < RSSI_THRESHOLD) {
                        triggerAlert("THEFT ALERT! Distance Exceeded.");
                    }
                });
            }
        }
    };

    // Runnable to poll RSSI every 1 second
    private final Runnable rssiRunnable = new Runnable() {
        @SuppressLint("MissingPermission")
        @Override
        public void run() {
            if (isConnected && bluetoothGatt != null) {
                bluetoothGatt.readRemoteRssi(); // Triggers onReadRemoteRssi callback
                rssiHandler.postDelayed(this, 1000); // Repeat every 1 second
            }
        }
    };

    private void startRssiPolling() {
        rssiHandler.post(rssiRunnable);
    }

    // --- ALERTS & UTILS ---

    private void triggerAlert(String message) {
        statusText.setText(message);
        // Play a high pitched beep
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
        rssiText.setText("RSSI: --");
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

    // --- PERMISSION HANDLING ---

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