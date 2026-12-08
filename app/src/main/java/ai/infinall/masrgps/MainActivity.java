package ai.infinall.masrgps;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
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
    private boolean voiceNavActive = false;
    private PointItem destination;
    private final List<PointItem> savedPoints = new ArrayList<>();
    private SharedPreferences prefs;

    static class PointItem {
        String name;
        double lat;
        double lon;

        PointItem(String name, double lat, double lon) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        prefs = getSharedPreferences("masr_gps", MODE_PRIVATE);

        File osmdroidBase = new File(getExternalFilesDir(null), "osmdroid");
        File osmdroidTiles = new File(osmdroidBase, "tiles");
        osmdroidBase.mkdirs();
        osmdroidTiles.mkdirs();

        Configuration.getInstance().setUserAgentValue(getPackageName());
        Configuration.getInstance().setOsmdroidBasePath(osmdroidBase);
        Configuration.getInstance().setOsmdroidTileCache(osmdroidTiles);

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(new Locale("ar"));
            }
        });

        buildUi();
        loadPoints();
        handleIntent(getIntent());

        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, 10);
        } else {
            startGps();
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText("Masr GPS - مصر GPS");
        title.setTextSize(20);
        title.setTextColor(Color.WHITE);
        title.setGravity(Gravity.CENTER);
        title.setPadding(12, 18, 12, 18);
        title.setBackgroundColor(Color.rgb(184, 135, 43));
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        map = new MapView(this);
        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setMultiTouchControls(true);
        map.getController().setZoom(12.0);
        map.getController().setCenter(new GeoPoint(30.0444, 31.2357));

        map.setOnLongClickListener(v -> {
            GeoPoint center = (GeoPoint) map.getMapCenter();
            askSavePoint(center.getLatitude(), center.getLongitude());
            return true;
        });

        root.addView(map, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.setPadding(6, 6, 6, 6);

        Button myLocation = makeButton("موقعي");
        Button saveHere = makeButton("حفظ هنا");
        Button points = makeButton("النقاط");
        Button stopVoice = makeButton("إيقاف الصوت");

        myLocation.setOnClickListener(v -> moveToCurrentLocation());
        saveHere.setOnClickListener(v -> saveCurrentOrCenter());
        points.setOnClickListener(v -> showPointsDialog());
        stopVoice.setOnClickListener(v -> stopVoiceNavigation());

        bar.addView(myLocation, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(saveHere, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(points, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(stopVoice, new LinearLayout.LayoutParams(0, -2, 1));

        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
    }

    private Button makeButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.rgb(46, 46, 46));
        b.setBackgroundColor(Color.rgb(215, 217, 221));
        return b;
    }

    private void startGps() {
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000, 2, this);
            locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000, 5, this);
        } catch (SecurityException e) {
            toast("صلاحية الموقع غير مفعلة");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == 10 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            startGps();
        } else {
            toast("التطبيق يحتاج صلاحية GPS");
        }
    }

    @Override
    public void onLocationChanged(Location location) {
        currentLocation = location;

        if (voiceNavActive && destination != null) {
            double distance = distanceMeters(location.getLatitude(), location.getLongitude(), destination.lat, destination.lon);
            double bearing = bearingDegrees(location.getLatitude(), location.getLongitude(), destination.lat, destination.lon);
            String dir = directionArabic(bearing);

            if (distance < 30) {
                speak("لقد وصلت إلى " + destination.name);
                voiceNavActive = false;
                return;
            }

            String distanceText = distance >= 1000
                    ? String.format(Locale.US, "%.1f كيلومتر", distance / 1000.0)
                    : ((int) distance) + " متر";

            speak("اتجه " + dir + ". المسافة المتبقية " + distanceText);
        }
    }

    private void moveToCurrentLocation() {
        if (currentLocation == null) {
            toast("انتظر تحديد GPS");
            return;
        }

        GeoPoint p = new GeoPoint(currentLocation.getLatitude(), currentLocation.getLongitude());
        map.getController().animateTo(p);
        map.getController().setZoom(16.0);
        addOrUpdateMarker("موقعي الحالي", p.getLatitude(), p.getLongitude(), false);
    }

    private void saveCurrentOrCenter() {
        if (currentLocation != null) {
            askSavePoint(currentLocation.getLatitude(), currentLocation.getLongitude());
        } else {
            GeoPoint center = (GeoPoint) map.getMapCenter();
            askSavePoint(center.getLatitude(), center.getLongitude());
        }
    }

    private void askSavePoint(double lat, double lon) {
        EditText input = new EditText(this);
        input.setHint("اسم النقطة");
        input.setInputType(InputType.TYPE_CLASS_TEXT);

        new AlertDialog.Builder(this)
                .setTitle("حفظ نقطة")
                .setMessage("الإحداثيات:\n" + lat + ", " + lon)
                .setView(input)
                .setPositiveButton("حفظ", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) name = "نقطة محفوظة";
                    PointItem item = new PointItem(name, lat, lon);
                    savedPoints.add(item);
                    savePoints();
                    addOrUpdateMarker(name, lat, lon, true);
                    toast("تم حفظ النقطة");
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void showPointsDialog() {
        if (savedPoints.isEmpty()) {
            toast("لا توجد نقاط محفوظة");
            return;
        }

        String[] names = new String[savedPoints.size()];
        for (int i = 0; i < savedPoints.size(); i++) {
            PointItem p = savedPoints.get(i);
            names[i] = p.name + "\n" + p.lat + ", " + p.lon;
        }

        new AlertDialog.Builder(this)
                .setTitle("النقاط المحفوظة")
                .setItems(names, (dialog, which) -> showPointActions(savedPoints.get(which)))
                .show();
    }

    private void showPointActions(PointItem point) {
        String[] actions = {"اعرض على الخريطة", "ابدأ ملاحة صوتية", "شارك الموقع", "احذف النقطة"};

        new AlertDialog.Builder(this)
                .setTitle(point.name)
                .setItems(actions, (d, which) -> {
                    if (which == 0) {
                        map.getController().animateTo(new GeoPoint(point.lat, point.lon));
                        map.getController().setZoom(16.0);
                    } else if (which == 1) {
                        startVoiceNavigation(point);
                    } else if (which == 2) {
                        sharePoint(point);
                    } else if (which == 3) {
                        savedPoints.remove(point);
                        savePoints();
                        refreshMarkers();
                    }
                })
                .show();
    }

    private void startVoiceNavigation(PointItem point) {
        if (currentLocation == null) {
            toast("انتظر تحديد GPS أولاً");
            return;
        }

        destination = point;
        voiceNavActive = true;
        map.getController().animateTo(new GeoPoint(point.lat, point.lon));
        addOrUpdateMarker("الوجهة: " + point.name, point.lat, point.lon, true);

        double dist = distanceMeters(currentLocation.getLatitude(), currentLocation.getLongitude(), point.lat, point.lon);
        String distanceText = dist >= 1000
                ? String.format(Locale.US, "%.1f كيلومتر", dist / 1000.0)
                : ((int) dist) + " متر";

        speak("بدأت الملاحة إلى " + point.name + ". المسافة " + distanceText);
    }

    private void stopVoiceNavigation() {
        voiceNavActive = false;
        destination = null;
        speak("تم إيقاف الملاحة الصوتية");
    }

    private void sharePoint(PointItem p) {
        String text = p.name + "\ngeo:" + p.lat + "," + p.lon + "?q=" + p.lat + "," + p.lon + "(" + Uri.encode(p.name) + ")";
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(send, "مشاركة الموقع"));
    }

    private void addOrUpdateMarker(String title, double lat, double lon, boolean destinationStyle) {
        Marker marker = new Marker(map);
        marker.setPosition(new GeoPoint(lat, lon));
        marker.setTitle(title);
        marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        map.getOverlays().add(marker);
        map.invalidate();
    }

    private void refreshMarkers() {
        map.getOverlays().clear();
        for (PointItem p : savedPoints) {
            addOrUpdateMarker(p.name, p.lat, p.lon, true);
        }
        map.invalidate();
    }

    private void loadPoints() {
        savedPoints.clear();
        try {
            JSONArray arr = new JSONArray(prefs.getString("points", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                savedPoints.add(new PointItem(
                        o.getString("name"),
                        o.getDouble("lat"),
                        o.getDouble("lon")
                ));
            }
            refreshMarkers();
        } catch (Exception e) {
            prefs.edit().remove("points").apply();
        }
    }

    private void savePoints() {
        try {
            JSONArray arr = new JSONArray();
            for (PointItem p : savedPoints) {
                JSONObject o = new JSONObject();
                o.put("name", p.name);
                o.put("lat", p.lat);
                o.put("lon", p.lon);
                arr.put(o);
            }
            prefs.edit().putString("points", arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;

        String raw = null;

        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            raw = intent.getData().toString();
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            raw = intent.getStringExtra(Intent.EXTRA_TEXT);
        }

        if (raw == null || raw.trim().isEmpty()) return;

        PointItem p = parsePoint(raw);
        if (p != null) {
            savedPoints.add(p);
            savePoints();
            addOrUpdateMarker(p.name, p.lat, p.lon, true);
            map.getController().animateTo(new GeoPoint(p.lat, p.lon));
            map.getController().setZoom(16.0);
            toast("تمت إضافة الموقع المرسل: " + p.name);
        } else {
            toast("لم أستطع قراءة الموقع المرسل");
        }
    }

    private PointItem parsePoint(String raw) {
        try {
            String decoded = Uri.decode(raw);

            Pattern latLon = Pattern.compile("(-?\\d+\\.\\d+)\\s*,\\s*(-?\\d+\\.\\d+)");
            Matcher m = latLon.matcher(decoded);

            if (m.find()) {
                double lat = Double.parseDouble(m.group(1));
                double lon = Double.parseDouble(m.group(2));

                if (Math.abs(lat) <= 90 && Math.abs(lon) <= 180) {
                    String name = "موقع مرسل";
                    int start = decoded.indexOf("(");
                    int end = decoded.indexOf(")");
                    if (start >= 0 && end > start) {
                        name = decoded.substring(start + 1, end).trim();
                    }
                    return new PointItem(name, lat, lon);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        float[] res = new float[1];
        Location.distanceBetween(lat1, lon1, lat2, lon2, res);
        return res[0];
    }

    private double bearingDegrees(double lat1, double lon1, double lat2, double lon2) {
        Location a = new Location("a");
        a.setLatitude(lat1);
        a.setLongitude(lon1);
        Location b = new Location("b");
        b.setLatitude(lat2);
        b.setLongitude(lon2);
        return (a.bearingTo(b) + 360) % 360;
    }

    private String directionArabic(double bearing) {
        if (bearing >= 337.5 || bearing < 22.5) return "شمالاً";
        if (bearing < 67.5) return "شمال شرق";
        if (bearing < 112.5) return "شرقاً";
        if (bearing < 157.5) return "جنوب شرق";
        if (bearing < 202.5) return "جنوباً";
        if (bearing < 247.5) return "جنوب غرب";
        if (bearing < 292.5) return "غرباً";
        return "شمال غرب";
    }

    private void speak(String text) {
        if (tts != null) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "masr_gps_voice");
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (map != null) map.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (map != null) map.onPause();
    }

    @Override
    protected void onDestroy() {
        if (tts != null) tts.shutdown();
        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
            } catch (SecurityException ignored) {
            }
        }
        super.onDestroy();
    }
    }
