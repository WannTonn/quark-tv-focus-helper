package local.quark.focushelper;

import android.app.Activity;
import android.content.Intent;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

/** Opening the launcher entry immediately retries startup with saved settings. */
public final class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private final Runnable refresh = new Runnable() {
        public void run() { status.setText(Recovery.status()); handler.postDelayed(this, 1000); }
    };
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this);
        LinearLayout column = new LinearLayout(this); column.setOrientation(LinearLayout.VERTICAL);
        int space = (int) (32 * getResources().getDisplayMetrics().density);
        column.setPadding(space, space, space, space); scroll.addView(column);
        TextView title = new TextView(this); title.setText("夸克焦点助手"); title.setTextSize(28); column.addView(title);
        status = new TextView(this); status.setTextSize(20); status.setPadding(0, space / 2, 0, space / 2);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); column.addView(status);
        TextView note = new TextView(this); note.setTextSize(18);
        int delay = getSharedPreferences("agent", 0).getInt("delay_ms", 3000) / 1000;
        note.setText("开机后自动恢复，保留当前 " + delay + " 秒延迟。\n若开机后尚未就绪，打开此图标即可重试。连接原来的 Wi-Fi，无需重新配对。\n无障碍服务需保持开启。");
        note.setPadding(0, 0, 0, space / 2); column.addView(note);
        Button retry = new Button(this); retry.setText("立即恢复"); retry.setMinHeight(space * 2);
        retry.setOnClickListener(v -> {
            getSharedPreferences("recovery", 0).edit().putBoolean("enabled", true).apply();
            Recovery.request(this);
        }); column.addView(retry);
        Button quark = new Button(this); quark.setText("打开夸克 TV"); quark.setMinHeight(space * 2);
        quark.setOnClickListener(v -> {
            Intent launch = getPackageManager().getLeanbackLaunchIntentForPackage("com.quark.yun.tv");
            if (launch == null) launch = getPackageManager().getLaunchIntentForPackage("com.quark.yun.tv");
            if (launch != null) startActivity(launch);
            else Toast.makeText(this, "未找到夸克 TV", Toast.LENGTH_SHORT).show();
        }); column.addView(quark);
        Button settings = new Button(this); settings.setText("无障碍设置"); settings.setMinHeight(space * 2);
        settings.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        column.addView(settings); setContentView(scroll); retry.requestFocus();
    }
    @Override protected void onResume() { super.onResume(); Recovery.request(this); handler.post(refresh); }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
}
