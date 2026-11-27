package io.github.wahdanz.loystudio;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;
import io.github.wahdanz.loystudio.display.LoyDisplayPlugin;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        // App-local plugins must be registered before the bridge starts.
        registerPlugin(LoyDisplayPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
