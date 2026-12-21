package com.ramlive;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.lang.Process;
import java.util.*;
import java.util.regex.*;
import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {
    static class Row {
        String pkg, label; Drawable icon; long kb;
    }
    // contoh baris: "    312,456K: com.app:proses (pid 123 / activities)"
    static final Pattern LINE = Pattern.compile("^\\s*([\\d,]+)\\s*[Kk]B?: (\\S+) \\(pid");

    final Handler ui = new Handler(Looper.getMainLooper());
    final Map<String, Row> cache = new HashMap<>();
    TextView head;
    ArrayAdapter<Row> adapter;
    volatile int generation;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        head = new TextView(this);
        head.setPadding(32, 32, 32, 32);
        head.setTextSize(16);
        ListView list = new ListView(this);
        adapter = new ArrayAdapter<Row>(this, android.R.layout.simple_list_item_1) {
            @Override public View getView(int i, View v, ViewGroup p) {
                TextView t = (TextView) super.getView(i, v, p);
                Row r = getItem(i);
                t.setText((i + 1) + ". " + r.label + "\n" + (r.kb / 1024) + " MB");
                int s = (int) (40 * getResources().getDisplayMetrics().density);
                if (r.icon != null) r.icon.setBounds(0, 0, s, s);
                t.setCompoundDrawables(r.icon, null, null, null);
                t.setCompoundDrawablePadding(32);
                return t;
            }
        };
        list.setAdapter(adapter);
        // ketuk = buka info aplikasi (bisa Paksa Berhenti)
        list.setOnItemClickListener((a, v, i, id) -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + adapter.getItem(i).pkg)));
            } catch (Exception e) {
                Toast.makeText(this, "Ini proses sistem", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(head);
        root.addView(list);
        setContentView(root);
    }

    @Override protected void onStart() {
        super.onStart();
        final int g = ++generation;
        try {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED)
                Shizuku.requestPermission(1);
        } catch (Exception ignored) { }
        new Thread(() -> {
            while (g == generation) {
                refresh(g);
                SystemClock.sleep(3000);
            }
        }).start();
    }

    @Override protected void onStop() {
        generation++;
        super.onStop();
    }

    Process shell() throws Exception {
        String cmd = "dumpsys meminfo";
        if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            java.lang.reflect.Method m = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            return (Process) m.invoke(null, new String[]{"sh", "-c", cmd}, null, null);
        }
        return Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
    }

    void refresh(int g) {
        Map<String, Long> use = new HashMap<>();
        try {
            Process p = shell();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                boolean section = false;
                String s;
                while ((s = in.readLine()) != null) {
                    if (s.startsWith("Total PSS by process")) { section = true; continue; }
                    if (!section) continue;
                    Matcher m = LINE.matcher(s);
                    if (!m.find()) break;
                    String pkg = m.group(2).split(":")[0];
                    long kb = Long.parseLong(m.group(1).replace(",", ""));
                    use.put(pkg, kb + (use.containsKey(pkg) ? use.get(pkg) : 0));
                }
            } finally { p.destroy(); }
        } catch (Exception ignored) { }

        List<Row> rows = new ArrayList<>();
        PackageManager pm = getPackageManager();
        for (Map.Entry<String, Long> e : use.entrySet()) {
            Row r = cache.get(e.getKey());
            if (r == null) {
                r = new Row();
                r.pkg = r.label = e.getKey();
                try {
                    ApplicationInfo a = pm.getApplicationInfo(r.pkg, 0);
                    r.label = a.loadLabel(pm).toString();
                    r.icon = a.loadIcon(pm);
                } catch (Exception ignored) { }
                cache.put(r.pkg, r);
            }
            Row c = new Row();
            c.pkg = r.pkg; c.label = r.label; c.icon = r.icon; c.kb = e.getValue();
            rows.add(c);
        }
        rows.sort((a, b) -> Long.compare(b.kb, a.kb));

        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mi);
        long used = mi.totalMem - mi.availMem;
        String text = "RAM terpakai: " + used / 1048576 + " / " + mi.totalMem / 1048576
                + " MB (" + used * 100 / mi.totalMem + "%)"
                + (rows.isEmpty() ? "\n\nDaftar aplikasi butuh akses: jalankan Shizuku lalu izinkan, atau pakai root."
                : "\nTerboros: " + rows.get(0).label);
        ui.post(() -> {
            if (g != generation) return;
            head.setText(text);
            adapter.setNotifyOnChange(false);
            adapter.clear();
            adapter.addAll(rows);
            adapter.notifyDataSetChanged();
        });
    }
}
