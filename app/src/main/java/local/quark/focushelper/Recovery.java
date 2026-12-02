package local.quark.focushelper;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;
import java.io.*;
import java.security.SecureRandom;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class Recovery {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean busy = new AtomicBoolean();
    private static volatile String state = "正在检查启动状态…";
    static String status() { return AgentConnection.isAlive() ? "已运行，蓝层清除助手已就绪" : state; }
    static void request(Context context) { request(context, null); }
    static void request(Context context, Runnable done) {
        if (!busy.compareAndSet(false, true)) { if (done != null) done.run(); return; }
        final Context app = context.getApplicationContext();
        worker.execute(new Runnable() { public void run() {
            try { recover(app); }
            catch (Exception e) {
                state = "恢复未完成，将自动重试。请确认已连接原来的 Wi-Fi。";
                Log.i("QuarkFocusHelper", "Recovery failed=" + e.getClass().getSimpleName() + "; " + e.getMessage());
            } finally { busy.set(false); if (done != null) done.run(); }
        }});
    }
    private static void recover(Context context) throws Exception {
        if (AgentConnection.isAlive()) return;
        SharedPreferences prefs = context.getSharedPreferences("recovery", 0);
        if (!prefs.getBoolean("enabled", true)) { state = "自动恢复已停用；点击立即恢复可重新启用。"; return; }
        if (!prefs.contains("adb_key")) { state = "首次启用需要电脑配置一次；之后开机自动恢复。"; return; }
        state = "正在恢复运行，请稍候…";
        if (Settings.Global.getInt(context.getContentResolver(), "adb_wifi_enabled", 0) != 1)
            Settings.Global.putInt(context.getContentResolver(), "adb_wifi_enabled", 1);
        int port = discover(context);
        if (port <= 0) { state = "等待 Wi-Fi 和无线调试就绪，稍后自动重试。"; return; }
        try (LocalAdb adb = new LocalAdb(context, port)) {
            String token = context.getSharedPreferences("agent", 0).getString("token", "");
            if (!token.matches("[a-fA-F0-9]{64}")) {
                byte[] random = new byte[32]; new SecureRandom().nextBytes(random);
                StringBuilder hex = new StringBuilder(); for (byte b : random) hex.append(String.format("%02x", b & 255));
                token = hex.toString();
                context.getSharedPreferences("agent", 0).edit().putString("token", token).commit();
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = context.getAssets().open("quark-binder-agent.dex")) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
            }
            String dex = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
            String output = adb.shell("umask 077; "
                + "for p in $(pidof quark_mode); do kill \"$p\"; done; "
                + "printf '%s' '" + dex + "' | base64 -d > /data/local/tmp/quark-binder-agent.dex && "
                + "printf '%s\\n' '" + token + "' > /data/local/tmp/quark-mode-config.txt && "
                + ": > /data/local/tmp/quark-mode-agent.log && "
                + "chmod 600 /data/local/tmp/quark-mode-config.txt /data/local/tmp/quark-mode-agent.log && "
                + "(setsid nohup env CLASSPATH=/data/local/tmp/quark-binder-agent.dex app_process /system/bin "
                + "--nice-name=quark_mode BinderModeAgent /data/local/tmp/quark-mode-config.txt "
                + "</dev/null >/data/local/tmp/quark-mode-agent.log 2>&1 & sleep 1; echo QFH_STARTED)");
            if (!output.contains("QFH_STARTED")) throw new IOException("Start rejected");
        }
        for (int i = 0; i < 8 && !AgentConnection.isAlive(); i++) Thread.sleep(250);
        state = AgentConnection.isAlive() ? "已运行" : "正在等待服务连接，将自动重试。";
        Log.i("QuarkFocusHelper", "Recovery authenticated=" + AgentConnection.isAlive());
    }
    private static int discover(Context context) throws Exception {
        NsdManager nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        CountDownLatch found = new CountDownLatch(1);
        int[] port = {0};
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            public void onDiscoveryStarted(String t) { }
            public void onDiscoveryStopped(String t) { }
            public void onStartDiscoveryFailed(String t, int e) { found.countDown(); }
            public void onStopDiscoveryFailed(String t, int e) { }
            public void onServiceLost(NsdServiceInfo info) { }
            public void onServiceFound(NsdServiceInfo info) {
                nsd.resolveService(info, new NsdManager.ResolveListener() {
                    public void onResolveFailed(NsdServiceInfo i, int e) { }
                    public void onServiceResolved(NsdServiceInfo i) {
                        try {
                            if (i.getHost() != null && (i.getHost().isLoopbackAddress()
                                || java.net.NetworkInterface.getByInetAddress(i.getHost()) != null)) {
                                port[0] = i.getPort(); found.countDown();
                            }
                        } catch (Exception ignored) { }
                    }
                });
            }
        };
        nsd.discoverServices("_adb-tls-connect._tcp.", NsdManager.PROTOCOL_DNS_SD, listener);
        try { found.await(4, TimeUnit.SECONDS); }
        finally { try { nsd.stopServiceDiscovery(listener); } catch (Exception ignored) { } }
        return port[0];
    }
}
