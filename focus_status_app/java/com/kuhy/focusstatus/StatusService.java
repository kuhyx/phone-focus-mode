package com.kuhy.focusstatus;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * Foreground service that keeps a persistent notification showing the
 * current state of the focus-mode daemon on the rooted phone. Re-reads
 * /data/local/tmp/focus_mode/status.json via root shell every ~5s and
 * updates the notification text. Notification carries a "\u21BB Recheck"
 * action that broadcasts to RecheckReceiver.
 */
public final class StatusService extends Service {

    private static final String CHANNEL_ID = "focus_status";
    private static final int NOTIF_ID = 1042;
    private static final long REFRESH_MS = 5_000L;

    private static final String STATUS_FILE = "/data/local/tmp/focus_mode/status.json";
    private static final String DAEMON_PID = "/data/local/tmp/focus_mode/daemon.pid";
    private static final String HOSTS_PID = "/data/local/tmp/focus_mode/hosts_enforcer.pid";
    private static final String DNS_PID = "/data/local/tmp/focus_mode/dns_enforcer.pid";
    private static final String LAUNCHER_PID = "/data/local/tmp/focus_mode/launcher_enforcer.pid";
    private static final String CURFEW_PID = "/data/local/tmp/focus_mode/curfew_enforcer.pid";

    private Handler handler;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        ensureChannel();
        startForeground(NOTIF_ID, buildNotification(null));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Immediate refresh so the user's launch / action feels responsive.
        handler.removeCallbacks(tick);
        handler.post(tick);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tick);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void refresh() {
        String json = RootShell.run("cat " + STATUS_FILE + " 2>/dev/null");
        Status s = Status.parse(json);
        s.daemonAlive = RootShell.pidAlive(DAEMON_PID);
        s.hostsAlive = RootShell.pidAlive(HOSTS_PID);
        s.dnsAlive = RootShell.pidAlive(DNS_PID);
        s.launcherAlive = RootShell.pidAlive(LAUNCHER_PID);
        s.curfewAlive = RootShell.pidAlive(CURFEW_PID);

        NotificationManager nm =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification(s));
        }
    }

    private void ensureChannel() {
        NotificationManager nm =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Status",
                NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification(Status s) {
        String title;
        String summary;
        String big;
        int icon;

        if (s == null) {
            title = "\u23F3 Starting";
            summary = "\u2026";
            big = "\u2026";
            icon = android.R.drawable.ic_menu_compass;
        } else {
            boolean focus = "focus".equals(s.mode);
            title = focus ? "\uD83C\uDFE0 Home" : "\u2708 Away";
            if (!s.daemonAlive) {
                title = "\u26A0\uFE0F Stopped";
            }
            String dist = (s.distanceM < 0)
                    ? "?"
                    : (s.distanceM + "m");
            summary = "\uD83D\uDCCD " + dist
                    + " \u00B7 \uD83D\uDEAB " + s.disabledCount
                    + " \u00B7 " + shortTime(s.lastCheckIso);
            big = buildBigText(s);
            icon = focus
                    ? android.R.drawable.ic_lock_idle_lock
                    : android.R.drawable.ic_menu_mylocation;
        }

        PendingIntent recheck = PendingIntent.getBroadcast(
                this, 0,
                new Intent(this, RecheckReceiver.class)
                        .setAction("com.kuhy.focusstatus.RECHECK"),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(icon)
                .setContentTitle(title)
                .setContentText(summary)
                .setStyle(new Notification.BigTextStyle().bigText(big))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_popup_sync,
                        "Re-check now", recheck).build());

        // One contextual curfew action:
        //   - demo running        -> Stop demo curfew      (force toggle)
        //   - real curfew active  -> Suspend till morning   (override toggle)
        //   - override set, idle  -> Re-arm curfew          (override toggle)
        //   - idle / daytime      -> Start demo curfew      (force toggle)
        // Demo lets you experience the full curfew on demand with a one-tap
        // off switch; the companion app/launcher/keyboard stay whitelisted so
        // the notification is always reachable to stop it.
        if (s != null) {
            String label;
            int actionIcon;
            PendingIntent pi;
            if (s.curfewForce) {
                label = "\u23F9 Demo";
                actionIcon = android.R.drawable.ic_menu_close_clear_cancel;
                pi = demoIntent();
            } else if (s.curfewActive) {
                label = "\u23F8 Curfew";
                actionIcon = android.R.drawable.ic_menu_close_clear_cancel;
                pi = overrideIntent();
            } else if (s.curfewOverride) {
                label = "\u25B6 Curfew";
                actionIcon = android.R.drawable.ic_lock_idle_lock;
                pi = overrideIntent();
            } else {
                label = "\u25B6 Demo";
                actionIcon = android.R.drawable.ic_media_play;
                pi = demoIntent();
            }
            b.addAction(new Notification.Action.Builder(actionIcon, label, pi).build());
        }
        return b.build();
    }

    private PendingIntent overrideIntent() {
        return PendingIntent.getBroadcast(this, 1,
                new Intent(this, CurfewToggleReceiver.class)
                        .setAction("com.kuhy.focusstatus.CURFEW_TOGGLE"),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent demoIntent() {
        return PendingIntent.getBroadcast(this, 2,
                new Intent(this, CurfewDemoReceiver.class)
                        .setAction("com.kuhy.focusstatus.CURFEW_DEMO"),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static String buildBigText(Status s) {
        StringBuilder sb = new StringBuilder();
        if ("focus".equals(s.mode)) {
            sb.append("\uD83C\uDFE0 Home\n");
        } else if ("normal".equals(s.mode)) {
            sb.append("\u2708 Away\n");
        } else {
            sb.append("Mode: ").append(s.mode).append('\n');
        }
        if (s.distanceM >= 0) {
            sb.append("\uD83D\uDCCD ").append(s.distanceM).append('m');
            if (s.thresholdM >= 0) {
                sb.append(" / ").append(s.thresholdM).append("m");
            }
            sb.append('\n');
        }
        if (!s.lat.isEmpty() && !s.lon.isEmpty()) {
            sb.append("\uD83C\uDF10 ").append(s.lat).append(", ").append(s.lon).append('\n');
        }
        sb.append("\uD83D\uDEAB ").append(s.disabledCount).append('\n');
        if (s.curfewForce) {
            sb.append("\uD83C\uDF19 \u25B6 Demo\n");
        } else if (s.curfewOverride) {
            sb.append("\uD83C\uDF19 \u23F8 Curfew\n");
        } else if (s.curfewActive) {
            sb.append("\uD83C\uDF19 Curfew\n");
        }
        sb.append("\u21BB ").append(
                s.lastCheckIso.isEmpty() ? "\u2014" : s.lastCheckIso).append('\n');
        sb.append("\u2699 ")
                .append(tag("focus", s.daemonAlive)).append(' ')
                .append(tag("hosts", s.hostsAlive)).append(' ')
                .append(tag("dns", s.dnsAlive)).append(' ')
                .append(tag("launcher", s.launcherAlive)).append(' ')
                .append(tag("curfew", s.curfewAlive));
        return sb.toString();
    }

    private static String tag(String name, boolean ok) {
        return (ok ? "\u2713" : "\u2717") + name;
    }

    private static String shortTime(String iso) {
        // Expect "YYYY-MM-DD HH:MM:SS"; show HH:MM:SS.
        if (iso == null || iso.length() < 19) {
            return iso == null ? "" : iso;
        }
        return iso.substring(11, 19);
    }
}
