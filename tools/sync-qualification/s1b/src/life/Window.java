package life;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Bundle;
import android.os.PowerManager;
import android.util.Log;
import android.widget.TextView;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;

public final class Window extends Activity {
    private static final String TAG = "S1bWindow";
    private ConnectivityManager manager;
    private PowerManager power;
    private Network wifi;
    private boolean foreground;
    private boolean enabled;
    private ServerSocket listener;
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        public void onReceive(Context context, Intent intent) {
            close("screen off");
        }
    };
    private final ConnectivityManager.NetworkCallback networks = new ConnectivityManager.NetworkCallback() {
        public void onAvailable(Network network) {
            runOnUiThread(() -> {
                if (wifi != null && !wifi.equals(network)) close("network changed");
                wifi = network;
                maybeOpen();
            });
        }
        public void onLost(Network network) {
            runOnUiThread(() -> {
                if (network.equals(wifi)) {
                    close("network lost");
                    wifi = null;
                }
            });
        }
    };

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        enabled = getIntent().getBooleanExtra("enable", false);
        manager = getSystemService(ConnectivityManager.class);
        power = getSystemService(PowerManager.class);
        TextView label = new TextView(this);
        label.setText("S1b isolated listener probe");
        setContentView(label);
        manager.registerNetworkCallback(new NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), networks);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screen, filter);
    }

    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        enabled = intent.getBooleanExtra("enable", false);
        if (!enabled) close("disabled");
        maybeOpen();
    }

    protected void onResume() {
        super.onResume();
        foreground = true;
        maybeOpen();
    }

    protected void onPause() {
        foreground = false;
        close("paused");
        super.onPause();
    }

    protected void onDestroy() {
        close("destroyed");
        manager.unregisterNetworkCallback(networks);
        unregisterReceiver(screen);
        super.onDestroy();
    }

    private void maybeOpen() {
        if (listener != null || !enabled || !foreground || wifi == null || !power.isInteractive()) return;
        try {
            listener = new ServerSocket(43524, 4, InetAddress.getLoopbackAddress());
            Log.i(TAG, "open");
        } catch (IOException failure) {
            Log.e(TAG, "bind failed", failure);
        }
    }

    private void close(String reason) {
        if (listener == null) return;
        try {
            listener.close();
            Log.i(TAG, "closed: " + reason);
        } catch (IOException failure) {
            Log.e(TAG, "close failed", failure);
        } finally {
            listener = null;
        }
    }
}
