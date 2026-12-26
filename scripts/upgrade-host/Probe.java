package org.openmetronome.upgradehost;

import android.app.Instrumentation;
import android.appwidget.*;
import android.content.*;
import android.os.Bundle;
import android.view.*;
import android.widget.TextView;

/** Independent launcher for disposable emulators. Never invokes a playback PendingIntent. */
public class Probe extends Instrumentation {
    private static final String APP = "org.openmetronome";
    private static final String[] TYPES = {"Mini", "Control", "AddActivity", "Statistics",
            "ActivityTemplate", "ActivityShortcuts"};

    private static void collect(View view, StringBuilder out) {
        if (view instanceof TextView) out.append(((TextView) view).getText()).append(' ');
        if (view.getContentDescription() != null) out.append(view.getContentDescription()).append(' ');
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), out);
        }
    }

    @Override public void onCreate(Bundle args) {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext();
            AppWidgetHost host = new AppWidgetHost(context, 140);
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            SharedPreferences ids = context.getSharedPreferences("ids", 0);
            boolean bind = "bind".equals(args.getString("mode"));
            host.startListening();
            for (String type : TYPES) {
                ComponentName provider = new ComponentName(APP, APP + ".widget." + type + "Widget");
                int id = ids.getInt(type, -1);
                if (bind) {
                    if (id != -1) throw new IllegalStateException("Host already used");
                    id = host.allocateAppWidgetId();
                    if (!manager.bindAppWidgetIdIfAllowed(id, provider) ||
                            !ids.edit().putInt(type, id).commit()) throw new IllegalStateException(type);
                }
                AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
                if (info == null || !provider.equals(info.provider)) throw new IllegalStateException(type);
                result.putInt(type, id);
                if (!bind) {
                    StringBuilder text = new StringBuilder();
                    collect(host.createView(context, id, info), text);
                    result.putString(type + "View", text.toString().replace('\n', ' '));
                }
            }
            host.stopListening();
            result.putString("probe", "PASS");
            finish(-1, result);
        } catch (Exception failure) {
            result.putString("failure", failure.toString());
            finish(0, result);
        }
    }
}
