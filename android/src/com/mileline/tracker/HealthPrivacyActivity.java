package com.mileline.tracker;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;

public final class HealthPrivacyActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        new AlertDialog.Builder(this)
            .setTitle("Mileline health data")
            .setMessage("When you tap Import heart rate, Mileline reads heart-rate measurements from Health Connect "
                + "for the selected run. It saves the average and peak BPM in Run History on this device. "
                + "Mileline does not upload Health Connect data or include it in shared cards or GPX exports. "
                + "You can revoke access in Health Connect settings. Clearing Mileline app data removes local run history.")
            .setPositiveButton(android.R.string.ok, (dialog, which) -> finish())
            .setOnDismissListener(dialog -> finish())
            .show();
    }
}
