package vn.inhaimat;

import android.app.Application;

import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.color.DynamicColors;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        PDFBoxResourceLoader.init(this);
        AppCompatDelegate.setDefaultNightMode(getSharedPreferences("ui", MODE_PRIVATE)
                .getInt("night", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM));
        // Android 12 trở lên: lấy màu theo hình nền (Material You).
        DynamicColors.applyToActivitiesIfAvailable(this);
    }
}
