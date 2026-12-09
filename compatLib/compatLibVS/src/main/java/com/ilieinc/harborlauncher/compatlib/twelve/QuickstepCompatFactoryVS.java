package com.ilieinc.harborlauncher.compatlib.twelve;

import android.app.IApplicationThread;
import android.window.IRemoteTransition;
import android.window.RemoteTransition;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import com.ilieinc.harborlauncher.compatlib.ActivityManagerCompat;
import com.ilieinc.harborlauncher.compatlib.ActivityOptionsCompat;
import com.ilieinc.harborlauncher.compatlib.RemoteTransitionCompat;
import com.ilieinc.harborlauncher.compatlib.eleven.QuickstepCompatFactoryVR;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;

@RequiresApi(31)
public class QuickstepCompatFactoryVS extends QuickstepCompatFactoryVR {

    @NonNull
    @Override
    public ActivityManagerCompat getActivityManagerCompat() {
        return new ActivityManagerCompatVS();
    }

    @NonNull
    @Override
    public ActivityOptionsCompat getActivityOptionsCompat() {
        return new ActivityOptionsCompatVS();
    }

    @NonNull
    @Override
    public RemoteTransitionCompat getRemoteTransitionCompat() {
        return this::createRemoteTransition;
    }

    // TODO remove this as it causing glitches on first launch opening/closing app
    private RemoteTransition createRemoteTransition(
            IRemoteTransition remoteTransition, IApplicationThread appThread, String debugName) {
        try {
            Class<?> remoteTransitionClass = Class.forName("android.window.RemoteTransition");
            Constructor<?> constructor =
                    remoteTransitionClass.getConstructor(
                            IRemoteTransition.class, IApplicationThread.class);
            return (RemoteTransition) constructor.newInstance(remoteTransition, appThread);
        } catch (ClassNotFoundException
                | IllegalAccessException
                | InstantiationException
                | InvocationTargetException
                | NoSuchMethodException e) {
            return super.getRemoteTransitionCompat()
                    .getRemoteTransition(remoteTransition, appThread, debugName);
        }
    }
}
