package com.alaa.headset;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.Virtualizer;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {
    private BluetoothAdapter adapter;
    private AudioManager audio;
    private TextView status, volumeLabel, balanceLabel;
    private SeekBar volumeBar, balanceBar;
    private Button scanBtn, toneBtn;
    private final List<BluetoothDevice> devices = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private ArrayAdapter<String> listAdapter;
    private boolean scanning = false;
    private AudioTrack tone;
    private Thread toneThread;
    private volatile boolean tonePlaying = false;
    private Equalizer equalizer;
    private BassBoost bassBoost;
    private Virtualizer virtualizer;
    private boolean fxEnabled = true;
    private int fxSession = -999;
    private LinearLayout eqContainer, presetRow;
    private TextView fxStatus, bassLabel, virtLabel;
    private SeekBar bassBar, virtBar;
    private Button fxToggle;
    private short[] bandLevels;
    private int bassStrength = 0, virtStrength = 0;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (BluetoothDevice.ACTION_FOUND.equals(a)) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (d != null) addDevice(d, false);
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(a)) {
                scanning = false;
                scanBtn.setText("ابحث عن السماعات");
                setStatus("خلص البحث. اضغط على اسم السماعة للاقتران أو الاتصال.");
            } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(a)) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                int state = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE);
                if (state == BluetoothDevice.BOND_BONDED && d != null) {
                    setStatus("تم الاقتران بـ " + safeName(d) + " ✅ جاري محاولة الاتصال...");
                    connectA2dp(d);
                    refreshBonded();
                } else if (state == BluetoothDevice.BOND_NONE) {
                    setStatus("الاقتران ما كملش. جرّب تاني أو من إعدادات البلوتوث.");
                }
            } else if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(a)) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                setStatus("متصل بـ " + (d != null ? safeName(d) : "السماعة") + " 🎧");
            } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(a)) {
                setStatus("انقطع الاتصال بالسماعة.");
            }
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        buildUi();
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        registerReceiver(receiver, f);
        ensurePermissions();
        initEffects(0);
        refreshBonded();
        syncVolume();
    }

    @Override protected void onResume() { super.onResume(); syncVolume(); }
    @Override protected void onDestroy() {
        try { unregisterReceiver(receiver); } catch (Exception ignored) {}
        stopTone();
        releaseEffects();
        if (adapter != null && hasScanPerm()) { try { adapter.cancelDiscovery(); } catch (Exception ignored) {} }
        super.onDestroy();
    }

    private TextView text(String s, int sp, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, 10, 0, 10);
        return t;
    }
    private Button button(String s, int bg) {
        Button btn = new Button(this);
        btn.setText(s); btn.setTextSize(18); btn.setTextColor(Color.WHITE);
        btn.setBackgroundColor(bg);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, 8, 0, 8); btn.setLayoutParams(p);
        return btn;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 48, 48, 48);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        scroll.addView(root);

        TextView title = text("🎧 موصّل السماعة", 28, true, Color.rgb(15, 118, 110));
        title.setGravity(Gravity.CENTER); root.addView(title);
        root.addView(text("حط السماعة في وضع الاقتران، وبعدين اضغط بحث واضغط على اسمها. أندرويد هيطلب تأكيدك مرة واحدة للاقتران، وبعدها الاتصال بيبقى أسرع.", 16, false, Color.DKGRAY));

        status = text("الحالة: جاهز", 17, true, Color.rgb(54, 83, 20));
        root.addView(status);

        scanBtn = button("ابحث عن السماعات", Color.rgb(15, 118, 110));
        scanBtn.setOnClickListener(v -> startScan());
        root.addView(scanBtn);

        Button settingsBtn = button("افتح إعدادات البلوتوث", Color.rgb(100, 116, 139));
        settingsBtn.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        root.addView(settingsBtn);

        root.addView(text("الأجهزة المقترنة والمكتشفة:", 18, true, Color.BLACK));
        ListView list = new ListView(this);
        list.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 520));
        listAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels);
        list.setAdapter(listAdapter);
        list.setOnItemClickListener((parent, view, pos, id) -> onDeviceClicked(devices.get(pos)));
        root.addView(list);

        root.addView(text("🔊 مستوى الصوت", 20, true, Color.rgb(15, 118, 110)));
        volumeLabel = text("", 16, false, Color.DKGRAY); root.addView(volumeLabel);
        volumeBar = new SeekBar(this);
        volumeBar.setMax(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        volumeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) audio.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0);
                updateVolumeLabel(p);
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        root.addView(volumeBar);
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        Button down = button("🔉 خفض الصوت", Color.rgb(100, 116, 139));
        Button up = button("🔊 ارفع الصوت", Color.rgb(15, 118, 110));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half.setMargins(6, 8, 6, 8); down.setLayoutParams(half); up.setLayoutParams(half);
        down.setOnClickListener(v -> stepVolume(-1));
        up.setOnClickListener(v -> stepVolume(1));
        volRow.addView(down); volRow.addView(up); root.addView(volRow);

        root.addView(text("🎚️ توازن السماعتين يمين / شمال", 20, true, Color.rgb(15, 118, 110)));
        root.addView(text("التوازن ده بيشتغل على صوت الاختبار اللي يتشغل من جوه البرنامج. ضبط التوازن لكل التطبيقات يكون من إعدادات إمكانية الوصول في الموبايل لو متاح عندك.", 15, false, Color.DKGRAY));
        balanceLabel = text("", 16, false, Color.DKGRAY); root.addView(balanceLabel);
        balanceBar = new SeekBar(this);
        balanceBar.setMax(200); balanceBar.setProgress(100);
        balanceBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                updateBalanceLabel(); applyBalance();
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        root.addView(balanceBar);
        LinearLayout balRow = new LinearLayout(this);
        balRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView right = text("يمين فقط", 14, false, Color.GRAY);
        TextView mid = text("النص = متساوي", 14, false, Color.GRAY); mid.setGravity(Gravity.CENTER);
        TextView left = text("شمال فقط", 14, false, Color.GRAY); left.setGravity(Gravity.END);
        LinearLayout.LayoutParams third = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        right.setLayoutParams(third); mid.setLayoutParams(third); left.setLayoutParams(third);
        balRow.addView(right); balRow.addView(mid); balRow.addView(left); root.addView(balRow);

        toneBtn = button("▶️ شغّل صوت اختبار", Color.rgb(217, 119, 6));
        toneBtn.setOnClickListener(v -> { if (tonePlaying) stopTone(); else startTone(); });
        root.addView(toneBtn);

        root.addView(text("🎛️ تعديل الصوت (معادل وباس)", 20, true, Color.rgb(15, 118, 110)));
        root.addView(text("حرّك السلايدرات عشان تزود أو تقلل كل تردد. التأثيرات على صوت النظام كله قد تشتغل أو لا حسب نوع الموبايل وإصدار أندرويد، لكنها بتشتغل بثبات على صوت الاختبار اللي يتشغل من جوه البرنامج.", 15, false, Color.DKGRAY));
        fxToggle = button("⏸️ أوقف تعديل الصوت", Color.rgb(15, 118, 110));
        fxToggle.setOnClickListener(v -> toggleFx());
        root.addView(fxToggle);
        fxStatus = text("", 15, false, Color.DKGRAY); root.addView(fxStatus);
        root.addView(text("إعدادات جاهزة:", 17, true, Color.BLACK));
        HorizontalScrollView presetScroll = new HorizontalScrollView(this);
        presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetScroll.addView(presetRow);
        root.addView(presetScroll);
        eqContainer = new LinearLayout(this);
        eqContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(eqContainer);
        bassLabel = text("", 16, false, Color.DKGRAY); root.addView(bassLabel);
        bassBar = new SeekBar(this); bassBar.setMax(1000);
        bassBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                bassStrength = p; updateFxLabels();
                if (bassBoost != null) { try { bassBoost.setStrength((short) p); } catch (Exception ignored) {} }
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        root.addView(bassBar);
        virtLabel = text("", 16, false, Color.DKGRAY); root.addView(virtLabel);
        virtBar = new SeekBar(this); virtBar.setMax(1000);
        virtBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                virtStrength = p; updateFxLabels();
                if (virtualizer != null) { try { virtualizer.setStrength((short) p); } catch (Exception ignored) {} }
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        root.addView(virtBar);
        updateFxLabels();

        Button accessBtn = button("افتح إعدادات إمكانية الوصول", Color.rgb(100, 116, 139));
        accessBtn.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        root.addView(accessBtn);

        updateBalanceLabel();
        setContentView(scroll);
    }

    private void setStatus(String s) { status.setText("الحالة: " + s); }

    private boolean hasScanPerm() {
        if (Build.VERSION.SDK_INT >= 31)
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
        return true;
    }
    private boolean hasConnectPerm() {
        if (Build.VERSION.SDK_INT >= 31)
            return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        return true;
    }
    private void ensurePermissions() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (!hasScanPerm()) need.add(Manifest.permission.BLUETOOTH_SCAN);
            if (!hasConnectPerm()) need.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else if (Build.VERSION.SDK_INT >= 23) {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1);
    }
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        refreshBonded();
    }

    private String safeName(BluetoothDevice d) {
        try {
            String n = hasConnectPerm() ? d.getName() : null;
            return n != null ? n : d.getAddress();
        } catch (SecurityException e) { return d.getAddress(); }
    }

    private void addDevice(BluetoothDevice d, boolean bondedSection) {
        for (BluetoothDevice x : devices)
            if (x.getAddress().equals(d.getAddress())) return;
        devices.add(d);
        boolean bonded = false;
        try { bonded = d.getBondState() == BluetoothDevice.BOND_BONDED; } catch (SecurityException ignored) {}
        labels.add((bonded ? "✅ مقترن: " : "🔎 ") + safeName(d));
        listAdapter.notifyDataSetChanged();
    }

    private void refreshBonded() {
        if (adapter == null || !hasConnectPerm()) return;
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded != null) for (BluetoothDevice d : bonded) addDevice(d, true);
        } catch (SecurityException ignored) {}
    }

    private void startScan() {
        if (adapter == null) { setStatus("الموبايل ده ما فيهوش بلوتوث."); return; }
        ensurePermissions();
        if (!hasScanPerm()) { setStatus("محتاج إذن البلوتوث عشان أبحث. وافق على الإذن وحاول تاني."); return; }
        if (!adapter.isEnabled()) {
            setStatus("البلوتوث مقفول، فعّله من النافذة اللي هتظهر.");
            startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
            return;
        }
        refreshBonded();
        try {
            if (adapter.isDiscovering()) adapter.cancelDiscovery();
            boolean ok = adapter.startDiscovery();
            scanning = ok;
            scanBtn.setText(ok ? "جاري البحث... اضغط للإيقاف" : "ابحث عن السماعات");
            if (!ok) setStatus("البحث ما بدأش. جرّب من إعدادات البلوتوث.");
            else setStatus("بدوّر على السماعات... خليك قريب منها وهي في وضع الاقتران.");
        } catch (SecurityException e) {
            setStatus("محتاج إذن البلوتوث عشان أبحث.");
        }
        if (scanning) scanBtn.setOnClickListener(v -> {
            try { adapter.cancelDiscovery(); } catch (Exception ignored) {}
            scanning = false; scanBtn.setText("ابحث عن السماعات");
            scanBtn.setOnClickListener(v2 -> startScan());
        });
    }

    private void onDeviceClicked(BluetoothDevice d) {
        if (!hasConnectPerm()) { ensurePermissions(); setStatus("وافق على إذن الاتصال الأول."); return; }
        try { if (adapter.isDiscovering()) adapter.cancelDiscovery(); } catch (Exception ignored) {}
        try {
            if (d.getBondState() == BluetoothDevice.BOND_BONDED) {
                setStatus("جاري الاتصال بـ " + safeName(d) + "...");
                connectA2dp(d);
            } else {
                setStatus("جاري الاقتران بـ " + safeName(d) + "، أكّد من النافذة اللي هتظهر.");
                boolean ok = d.createBond();
                if (!ok) setStatus("الاقتران ما بدأش. جرّب من إعدادات البلوتوث.");
            }
        } catch (SecurityException e) {
            setStatus("محتاج إذن الاتصال بالبلوتوث.");
        }
    }

    private void connectA2dp(final BluetoothDevice d) {
        if (adapter == null) return;
        adapter.getProfileProxy(this, new BluetoothProfile.ServiceListener() {
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                boolean done = false;
                try {
                    Method m = proxy.getClass().getMethod("connect", BluetoothDevice.class);
                    Object r = m.invoke(proxy, d);
                    done = Boolean.TRUE.equals(r);
                } catch (Exception ignored) {}
                if (done) setStatus("بعتّ طلب الاتصال لـ " + safeName(d) + "، استنى ثواني 🎧");
                else setStatus("السماعة مقترنة. لو ما اتصلتش لوحدها، شغّلها واضغط عليها تاني أو من إعدادات البلوتوث.");
                adapter.closeProfileProxy(profile, proxy);
            }
            public void onServiceDisconnected(int profile) {}
        }, BluetoothProfile.A2DP);
    }

    private void syncVolume() {
        if (volumeBar == null) return;
        int v = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        volumeBar.setProgress(v);
        updateVolumeLabel(v);
    }
    private void updateVolumeLabel(int v) {
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int pct = max > 0 ? Math.round(100f * v / max) : 0;
        volumeLabel.setText("الصوت دلوقتي: " + pct + "%");
    }
    private void stepVolume(int dir) {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
            dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
        syncVolume();
    }

    private float[] balanceGains() {
        int p = balanceBar.getProgress(); // 0 = right only (RTL start), 200 = left only
        float right = p <= 100 ? 1f : (200 - p) / 100f;
        float left = p >= 100 ? 1f : p / 100f;
        return new float[]{left, right};
    }
    private void updateBalanceLabel() {
        int p = balanceBar.getProgress();
        if (p == 100) balanceLabel.setText("التوازن: متساوي يمين وشمال");
        else if (p < 100) balanceLabel.setText("التوازن: اليمين أعلى (" + (100 - p) + "%)");
        else balanceLabel.setText("التوازن: الشمال أعلى (" + (p - 100) + "%)");
    }
    @SuppressWarnings("deprecation")
    private void applyBalance() {
        if (tone != null) {
            float[] g = balanceGains();
            try { tone.setStereoVolume(g[0], g[1]); } catch (Exception ignored) {}
        }
    }

    private void startTone() {
        stopTone();
        final int rate = 44100;
        int minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        tone = new AudioTrack.Builder()
            .setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(new AudioFormat.Builder()
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(Math.max(minBuf, rate))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build();
        applyBalance();
        if (equalizer == null && bassBoost == null && virtualizer == null)
            initEffects(tone.getAudioSessionId());
        tone.play();
        tonePlaying = true;
        toneBtn.setText("⏹️ وقّف صوت الاختبار");
        toneThread = new Thread(() -> {
            short[] buf = new short[2048];
            double phase = 0;
            double step = 2 * Math.PI * 440 / rate;
            while (tonePlaying) {
                for (int i = 0; i < buf.length; i += 2) {
                    short s = (short) (Math.sin(phase) * 9000);
                    buf[i] = s; buf[i + 1] = s;
                    phase += step;
                    if (phase > 2 * Math.PI) phase -= 2 * Math.PI;
                }
                if (tone != null) tone.write(buf, 0, buf.length);
            }
        });
        toneThread.start();
        Toast.makeText(this, "حرّك سلايدر التوازن واسمع الفرق يمين وشمال", Toast.LENGTH_SHORT).show();
    }

    private void stopTone() {
        tonePlaying = false;
        if (toneThread != null) { try { toneThread.join(300); } catch (Exception ignored) {} toneThread = null; }
        if (tone != null) {
            try { tone.stop(); } catch (Exception ignored) {}
            tone.release(); tone = null;
        }
        if (toneBtn != null) toneBtn.setText("▶️ شغّل صوت اختبار");
    }

    private void releaseEffects() {
        if (equalizer != null) { try { equalizer.release(); } catch (Exception ignored) {} equalizer = null; }
        if (bassBoost != null) { try { bassBoost.release(); } catch (Exception ignored) {} bassBoost = null; }
        if (virtualizer != null) { try { virtualizer.release(); } catch (Exception ignored) {} virtualizer = null; }
        fxSession = -999;
    }

    private void initEffects(int sessionId) {
        releaseEffects();
        fxSession = sessionId;
        try { equalizer = new Equalizer(0, sessionId); } catch (Exception e) { equalizer = null; }
        try { bassBoost = new BassBoost(0, sessionId); } catch (Exception e) { bassBoost = null; }
        try { virtualizer = new Virtualizer(0, sessionId); } catch (Exception e) { virtualizer = null; }
        applyFxState();
        rebuildPresets();
        rebuildEqUi();
        updateFxLabels();
        if (fxStatus != null) {
            if (equalizer != null || bassBoost != null || virtualizer != null)
                fxStatus.setText(sessionId == 0
                    ? "تعديل الصوت مربوط بصوت الوسائط في النظام (قد يختلف تأثيره حسب الجهاز)."
                    : "تعديل الصوت مربوط بصوت الاختبار داخل البرنامج.");
            else
                fxStatus.setText("الجهاز رفض تأثيرات الصوت دلوقتي. شغّل صوت الاختبار وجرّب تاني، أو جرّب من إعدادات الصوت في الموبايل.");
        }
    }

    private void applyFxState() {
        try { if (equalizer != null) equalizer.setEnabled(fxEnabled); } catch (Exception ignored) {}
        try {
            if (bassBoost != null) { bassBoost.setStrength((short) bassStrength); bassBoost.setEnabled(fxEnabled); }
        } catch (Exception ignored) {}
        try {
            if (virtualizer != null) { virtualizer.setStrength((short) virtStrength); virtualizer.setEnabled(fxEnabled); }
        } catch (Exception ignored) {}
        if (equalizer != null && bandLevels != null) {
            try {
                int n = Math.min(bandLevels.length, equalizer.getNumberOfBands());
                for (short i = 0; i < n; i++) equalizer.setBandLevel(i, bandLevels[i]);
            } catch (Exception ignored) {}
        }
        if (fxToggle != null) fxToggle.setText(fxEnabled ? "⏸️ أوقف تعديل الصوت" : "▶️ شغّل تعديل الصوت");
    }

    private void toggleFx() { fxEnabled = !fxEnabled; applyFxState(); }

    private void updateFxLabels() {
        if (bassLabel != null)
            bassLabel.setText("🔊 تقوية الباس Bass: " + Math.round(bassStrength / 10f) + "%"
                + (bassBoost == null ? " (غير متاح على الجهاز دلوقتي)" : ""));
        if (virtLabel != null)
            virtLabel.setText("🌐 صوت محيطي Virtualizer: " + Math.round(virtStrength / 10f) + "%"
                + (virtualizer == null ? " (غير متاح على الجهاز دلوقتي)" : ""));
    }

    private Button presetButton(String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label); b.setTextSize(15); b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.rgb(100, 116, 139));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.setMargins(6, 8, 6, 8); b.setLayoutParams(p);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void rebuildPresets() {
        if (presetRow == null) return;
        presetRow.removeAllViews();
        presetRow.addView(presetButton("عادي", () -> applyQuickPreset(0)));
        presetRow.addView(presetButton("باس قوي", () -> applyQuickPreset(1)));
        presetRow.addView(presetButton("صوت واضح", () -> applyQuickPreset(2)));
        presetRow.addView(presetButton("أغاني", () -> applyQuickPreset(3)));
        if (equalizer != null) {
            try {
                short count = equalizer.getNumberOfPresets();
                for (short i = 0; i < count; i++) {
                    final short idx = i;
                    String name = equalizer.getPresetName(i);
                    presetRow.addView(presetButton(name, () -> {
                        try {
                            equalizer.usePreset(idx);
                            fxEnabled = true; applyFxState(); rebuildEqUi();
                        } catch (Exception ignored) {}
                    }));
                }
            } catch (Exception ignored) {}
        }
    }

    private void applyQuickPreset(int kind) {
        if (equalizer == null) {
            Toast.makeText(this, "المعادل غير متاح على الجهاز دلوقتي، شغّل صوت الاختبار وجرّب", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            short bands = equalizer.getNumberOfBands();
            short[] range = equalizer.getBandLevelRange();
            int lo = range[0], hi = range[1];
            bandLevels = new short[bands];
            for (short i = 0; i < bands; i++) {
                double frac = bands == 1 ? 0 : (double) i / (bands - 1); // 0 = lowest freq
                double level;
                if (kind == 0) level = 0;
                else if (kind == 1) level = hi * (1 - frac) * 0.9;              // bass heavy
                else if (kind == 2) level = hi * (0.3 + 0.6 * frac);            // clear / treble
                else level = hi * (Math.abs(frac - 0.5) * 1.2 - 0.1);          // music V shape
                short v = (short) Math.max(lo, Math.min(hi, Math.round(level)));
                bandLevels[i] = v;
                equalizer.setBandLevel(i, v);
            }
            if (kind == 1 && bassBar != null) bassBar.setProgress(800);
            if (kind == 0 && bassBar != null) bassBar.setProgress(0);
            fxEnabled = true; applyFxState(); rebuildEqUi();
        } catch (Exception ignored) {}
    }

    private String freqLabel(int milliHz) {
        int hz = milliHz / 1000;
        if (hz >= 1000) return String.format(java.util.Locale.US, "%.1f kHz", hz / 1000f);
        return hz + " Hz";
    }

    private void rebuildEqUi() {
        if (eqContainer == null) return;
        eqContainer.removeAllViews();
        if (equalizer == null) {
            eqContainer.addView(text("المعادل غير متاح على الجهاز دلوقتي. شغّل صوت الاختبار وجرّب تاني.", 15, false, Color.DKGRAY));
            return;
        }
        try {
            short bands = equalizer.getNumberOfBands();
            short[] range = equalizer.getBandLevelRange();
            final int lo = range[0], hi = range[1];
            if (bandLevels == null || bandLevels.length != bands) {
                bandLevels = new short[bands];
                for (short i = 0; i < bands; i++) bandLevels[i] = equalizer.getBandLevel(i);
            }
            for (short i = 0; i < bands; i++) {
                final short band = i;
                final TextView label = text("", 16, false, Color.DKGRAY);
                final String freq = freqLabel(equalizer.getCenterFreq(band));
                label.setText("تردد " + freq + ": " + String.format(java.util.Locale.US, "%.1f", bandLevels[band] / 100f) + " dB");
                eqContainer.addView(label);
                SeekBar bar = new SeekBar(this);
                bar.setMax(hi - lo);
                bar.setProgress(bandLevels[band] - lo);
                bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                        short level = (short) (lo + p);
                        bandLevels[band] = level;
                        label.setText("تردد " + freq + ": " + String.format(java.util.Locale.US, "%.1f", level / 100f) + " dB");
                        if (fromUser && equalizer != null) {
                            try { equalizer.setBandLevel(band, level); } catch (Exception ignored) {}
                        }
                    }
                    public void onStartTrackingTouch(SeekBar sb) {}
                    public void onStopTrackingTouch(SeekBar sb) {}
                });
                eqContainer.addView(bar);
            }
        } catch (Exception e) {
            eqContainer.addView(text("المعادل غير متاح على الجهاز دلوقتي.", 15, false, Color.DKGRAY));
        }
    }
}
