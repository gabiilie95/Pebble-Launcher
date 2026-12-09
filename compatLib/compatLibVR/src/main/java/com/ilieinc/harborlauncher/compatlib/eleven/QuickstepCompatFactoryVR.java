package com.ilieinc.harborlauncher.compatlib.eleven;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import com.ilieinc.harborlauncher.compatlib.ActivityManagerCompat;
import com.ilieinc.harborlauncher.compatlib.ActivityOptionsCompat;
import com.ilieinc.harborlauncher.compatlib.ten.QuickstepCompatFactoryVQ;

@RequiresApi(30)
public class QuickstepCompatFactoryVR extends QuickstepCompatFactoryVQ {

    @NonNull
    @Override
    public ActivityManagerCompat getActivityManagerCompat() {
        return new ActivityManagerCompatVR();
    }

    @NonNull
    @Override
    public ActivityOptionsCompat getActivityOptionsCompat() {
        return new ActivityOptionsCompatVR();
    }
}
