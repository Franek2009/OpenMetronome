package s1a;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

/** Foreground owner for the isolated transport probe. */
public final class GateWindow extends Activity {
    static volatile Consumer<String> closeGate;
    static volatile CountDownLatch resumed;
    private ConnectivityManager manager;
    private Network wifi;

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        public void onReceive(Context context, Intent intent) {
            signal("screen-off");
        }
    };
    private final ConnectivityManager.NetworkCallback networks = new ConnectivityManager.NetworkCallback() {
        public void onAvailable(Network network) {
            runOnUiThread(() -> {
                if (wifi != null && !wifi.equals(network)) signal("network-changed");
                wifi = network;
            });
        }
        public void onLost(Network network) {
            runOnUiThread(() -> {
                if (network.equals(wifi)) {
                    wifi = null;
                    signal("network-lost");
                }
            });
        }
    };

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView label = new TextView(this);
        label.setText("Isolated authentication probe");
        setContentView(label);
        manager = getSystemService(ConnectivityManager.class);
        manager.registerNetworkCallback(new NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), networks);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screen, filter);
    }

    protected void onResume() {
        super.onResume();
        if (resumed != null) resumed.countDown();
    }

    protected void onPause() {
        signal("background");
        super.onPause();
    }

    protected void onDestroy() {
        signal("destroyed");
        manager.unregisterNetworkCallback(networks);
        unregisterReceiver(screen);
        super.onDestroy();
    }

    private void signal(String reason) {
        Consumer<String> callback = closeGate;
        if (callback != null) callback.accept(reason);
        Log.i("S1bGate", reason);
    }
}
