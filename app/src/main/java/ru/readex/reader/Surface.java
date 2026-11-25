package ru.readex.reader;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

class Surface extends Activity {
    static final int PAPER = Color.rgb(245,248,249), INK = Color.rgb(25,36,44),
        MUTED = Color.rgb(77,92,102), GREEN = Color.rgb(36,86,113);
    int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    void mount(View root) { mount(root,true); }
    void mount(View root,boolean keyboardInsets) {
        getWindow().setStatusBarColor(PAPER);
        getWindow().setNavigationBarColor(PAPER);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                int types=WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout();
                if(keyboardInsets)types|=WindowInsets.Type.ime();
                android.graphics.Insets bars = insets.getInsets(types);
                v.setPadding(bars.left,bars.top,bars.right,bars.bottom);
                return insets;
            });
        }
        root.setBackgroundColor(PAPER);
        setContentView(root);
    }
}
