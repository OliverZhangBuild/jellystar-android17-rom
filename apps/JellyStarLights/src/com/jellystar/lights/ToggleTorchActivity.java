package com.jellystar.lights;

import android.app.Activity;
import android.os.Bundle;

public class ToggleTorchActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TorchManager.toggleAsync(getApplicationContext(), null);
        finish();
    }
}
