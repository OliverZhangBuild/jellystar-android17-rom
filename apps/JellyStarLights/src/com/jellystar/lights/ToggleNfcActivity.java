package com.jellystar.lights;

import android.app.Activity;
import android.os.Bundle;

public class ToggleNfcActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LedBeltClient.toggleNfcAsync(getApplicationContext(), null);
        finish();
    }
}
