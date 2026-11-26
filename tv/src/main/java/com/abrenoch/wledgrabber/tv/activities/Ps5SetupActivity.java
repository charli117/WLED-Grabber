package com.abrenoch.wledgrabber.tv.activities;

import android.os.Bundle;

import androidx.fragment.app.FragmentActivity;
import androidx.leanback.app.GuidedStepSupportFragment;

import com.abrenoch.wledgrabber.tv.fragments.settings.Ps5SetupStepFragment;

/** Leanback GuidedStep host for LAN PS5 discovery, pairing, and priority settings. */
public class Ps5SetupActivity extends FragmentActivity {

    @Override
    protected void attachBaseContext(android.content.Context newBase) {
        super.attachBaseContext(
                com.abrenoch.wledgrabber.common.util.LocaleHelper.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null) {
            GuidedStepSupportFragment.addAsRoot(this, new Ps5SetupStepFragment(),
                    android.R.id.content);
        }
    }
}
