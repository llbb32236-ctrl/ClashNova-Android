package io.github.llbb32236ctrl.clashnova;

import android.app.Application;

public class NovaApp extends Application {
    public static NovaController controller;

    @Override
    public void onCreate() {
        super.onCreate();
        controller = new NovaController(this);
        controller.init();
    }
}
