package ai.infinall.masrgps;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity implements LocationListener {
    private MapView map;
    private LocationManager locationManager;
    private Location currentLocation;
    private TextToSpeech tts;
    private SharedPreferences prefs;
    private final List<SavedPoint> points = new ArrayList<>();
    private SavedPoint destination;
    private boolean voiceNavigation = false;

    private static class SavedPoint {
        final String name;
        final double lat, lon;
        SavedPoint(String name, double lat, double lon) {
            this.name = name; this.lat = lat; this.lon = lon;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("masr_gps", MODE_PRIVATE);
        File base = new File(getExternalFilesDir(null), "osmdroid");
        File tiles = new File(base, "tiles");
        base.mkdirs(); tiles.mkdirs();
        Configuration.getInstance().setUserAgentValue(getPackageName());
        Configuration.getInstance().setOsmdroidBasePath(base);
        Configuration.getInstance().setOsmdroidTileCache(tiles);
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) tts.setLanguage(new Locale("ar"));
        });
        buildUi();
        loadPoints();
        handleIntent(getIntent());
        requestGpsPermission();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("Masr GPS - مصر GPS");
        title.setTextSize(20); title.setTextColor(0xffffffff);
        title.setGravity(Gravity.CENTER); title.setPadding(12, 18, 12, 18);
        title.setBackgroundColor(0xff006c4f);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        map = new MapView(this);
        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setMultiTouchControls(true);
        map.getController().setZoom(12);
        map.getController().setCenter(new GeoPoint(30.0444, 31.2357));
        map.setOnLongClickListener(v -> {
            GeoPoint p = (GeoPoint) map.getMapCenter();
            askSavePoint(p.getLatitude(), p.getLongitude());
            return true;
        });
        root.addView(map, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        Button locate = button("موقعي");
        Button save = button("حفظ هنا");
        Button list = button("النقاط");
        Button stop = button("إيقاف الصوت");
        locate.setOnClickListener(v -> moveToCurrentLocation());
        save.setOnClickListener(v -> saveCurrentOrCenter());
        list.setOnClickListener(v -> showPoints());
        stop.setOnClickListener(v -> stopVoiceNavigation());
        for (Button b : new Button[]{locate, save, list, stop})
            bar.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bar);
        setContentView(root);
    }

    private Button button(String label) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false); return b;
    }

    private void requestGpsPermission() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 10);
        } else startGps();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == 10 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startGps();
        else toast("يلزم السماح بالوصول إلى الموقع لتشغيل GPS");
    }

    private void startGps() {
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000, 2, this);
            locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000, 5, this);
        } catch (SecurityException e) { toast("تعذر تشغيل GPS"); }
    }

    @Override public void onLocationChanged(Location location) {
        currentLocation = location;
        if (voiceNavigation && destination != null) {
            float[] result = new float[1];
            Location.distanceBetween(location.getLatitude(), location.getLongitude(),
                    destination.lat, destination.lon, result);
            if (result[0] < 30) {
                speak("وصلت إلى " + destination.name);
                voiceNavigation = false;
            }
        }
    }

    private void moveToCurrentLocation() {
        if (currentLocation == null) { toast("جارٍ تحديد موقعك، تأكد من تشغيل GPS"); return; }
        GeoPoint p = new GeoPoint(currentLocation.getLatitude(), currentLocation.getLongitude());
        map.getController().animateTo(p); map.getController().setZoom(16);
        addMarker("موقعي الحالي", p.getLatitude(), p.getLongitude());
    }

    private void saveCurrentOrCenter() {
        if (currentLocation != null) askSavePoint(currentLocation.getLatitude(), currentLocation.getLongitude());
        else {
            GeoPoint p = (GeoPoint) map.getMapCenter();
            askSavePoint(p.getLatitude(), p.getLongitude());
        }
    }

    private void askSavePoint(double lat, double lon) {
        EditText input = new EditText(this); input.setHint("اسم النقطة");
        new AlertDialog.Builder(this).setTitle("حفظ نقطة")
                .setMessage("الإحداثيات: " + lat + ", " + lon).setView(input)
                .setPositiveButton("حفظ", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) name = "نقطة محفوظة";
                    SavedPoint p = new SavedPoint(name, lat, lon);
                    points.add(p); savePoints(); addMarker(name, lat, lon); toast("تم حفظ النقطة");
                }).setNegativeButton("إلغاء", null).show();
    }

    private void showPoints() {
        if (points.isEmpty()) { toast("لا توجد نقاط محفوظة"); return; }
        String[] names = new String[points.size()];
        for (int i = 0; i < points.size(); i++) names[i] = points.get(i).name;
        new AlertDialog.Builder(this).setTitle("النقاط المحفوظة").setItems(names,
                (d, index) -> pointActions(points.get(index))).show();
    }

    private void pointActions(SavedPoint p) {
        String[] actions = {"عرض على الخريطة", "ملاحة صوتية مباشرة", "مشاركة الموقع", "حذف"};
        new AlertDialog.Builder(this).setTitle(p.name).setItems(actions, (d, choice) -> {
            if (choice == 0) {
                map.getController().animateTo(new GeoPoint(p.lat, p.lon)); map.getController().setZoom(16);
            } else if (choice == 1) {
                if (currentLocation == null) { toast("انتظر تحديد موقعك أولاً"); return; }
                destination = p; voiceNavigation = true;
                float[] result = new float[1];
                Location.distanceBetween(currentLocation.getLatitude(), currentLocation.getLongitude(),
                        p.lat, p.lon, result);
                speak("بدأ التوجيه المباشر إلى " + p.name + ". المسافة " + (int) result[0] + " متر");
            } else if (choice == 2) {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_TEXT, p.name + "\ngeo:" + p.lat + "," + p.lon);
                startActivity(Intent.createChooser(send, "مشاركة الموقع"));
            } else {
                points.remove(p); savePoints(); refreshMarkers();
            }
        }).show();
    }

    private void stopVoiceNavigation() {
        voiceNavigation = false; destination = null;
        if (tts != null) tts.stop();
        toast("تم إيقاف الصوت");
    }

    private void speak(String value) {
        if (tts != null) tts.speak(value, TextToSpeech.QUEUE_FLUSH, null, "masr_gps");
    }

    private void addMarker(String title, double lat, double lon) {
        Marker marker = new Marker(map);
        marker.setPosition(new GeoPoint(lat, lon)); marker.setTitle(title);
        marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        map.getOverlays().add(marker); map.invalidate();
    }

    private void refreshMarkers() {
        map.getOverlays().clear();
        for (SavedPoint p : points) addMarker(p.name, p.lat, p.lon);
    }

    private void loadPoints() {
        points.clear();
        try {
            JSONArray array = new JSONArray(prefs.getString("points", "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                points.add(new SavedPoint(o.getString("name"), o.getDouble("lat"), o.getDouble("lon")));
            }
        } catch (Exception ignored) { prefs.edit().remove("points").apply(); }
        refreshMarkers();
    }

    private void savePoints() {
        try {
            JSONArray array = new JSONArray();
            for (SavedPoint p : points) {
                JSONObject o = new JSONObject();
                o.put("name", p.name); o.put("lat", p.lat); o.put("lon", p.lon); array.put(o);
            }
            prefs.edit().putString("points", array.toString()).apply();
        } catch (Exception ignored) { }
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String raw = null;
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null)
            raw = intent.getData().toString();
        else if (Intent.ACTION_SEND.equals(intent.getAction()))
            raw = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (raw == null) return;
        Matcher m = Pattern.compile("(-?\\d+(?:\\.\\d+)?)\\s*,\\s*(-?\\d+(?:\\.\\d+)?)").matcher(Uri.decode(raw));
        if (m.find()) {
            try {
                double lat = Double.parseDouble(m.group(1)), lon = Double.parseDouble(m.group(2));
                if (Math.abs(lat) <= 90 && Math.abs(lon) <= 180) {
                    SavedPoint p = new SavedPoint("موقع مستلم", lat, lon);
                    points.add(p); savePoints(); addMarker(p.name, lat, lon);
                    map.getController().animateTo(new GeoPoint(lat, lon)); map.getController().setZoom(16);
                }
            } catch (Exception ignored) { }
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent); setIntent(intent); handleIntent(intent);
    }
    @Override protected void onResume() { super.onResume(); if (map != null) map.onResume(); }
    @Override protected void onPause() { if (map != null) map.onPause(); super.onPause(); }
    @Override protected void onDestroy() {
        if (locationManager != null) {
            try { locationManager.removeUpdates(this); } catch (SecurityException ignored) { }
        }
        if (tts != null) tts.shutdown();
        if (map != null) map.onDetach();
        super.onDestroy();
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
