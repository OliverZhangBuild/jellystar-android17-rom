package com.jellystar.lights;

import android.app.Activity;
import android.os.Bundle;

public class ToggleLedBeltActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LedBeltClient.toggleAsync(getApplicationContext(), null);
        finish();
    }
}
