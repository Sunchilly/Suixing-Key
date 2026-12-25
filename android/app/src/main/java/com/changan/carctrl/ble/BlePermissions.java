package com.changan.carctrl.ble;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.os.Build;
import java.util.ArrayList;
import java.util.List;

/* loaded from: C:\Users\Administrator\WorkBuddy\2026-12-15-10-30-09\work\restore\v184_dex\classes.dex */
public final class BlePermissions {
    private BlePermissions() {
    }

    public static String[] required() {
        if (Build.VERSION.SDK_INT >= 31) {
            return new String[]{"android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"};
        }
        return new String[]{"android.permission.BLUETOOTH", "android.permission.BLUETOOTH_ADMIN", "android.permission.ACCESS_FINE_LOCATION"};
    }

    public static List<String> missing(Context context) {
        ArrayList arrayList = new ArrayList();
        for (String str : required()) {
            if (context.checkSelfPermission(str) != 0) {
                arrayList.add(str);
            }
        }
        return arrayList;
    }

    public static boolean hasAll(Context context) {
        return missing(context).isEmpty();
    }

    public static boolean adapterEnabled(Context context) {
        try {
            BluetoothManager bluetoothManager = (BluetoothManager) context.getApplicationContext().getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bluetoothManager == null ? null : bluetoothManager.getAdapter();
            if (adapter != null) {
                return adapter.isEnabled();
            }
            return false;
        } catch (Throwable th) {
            return false;
        }
    }

    public static String userMessage(Context context) {
        return !adapterEnabled(context) ? "蓝牙未开启" : !hasAll(context) ? "蓝牙权限未授予" : "蓝牙已就绪";
    }
}
