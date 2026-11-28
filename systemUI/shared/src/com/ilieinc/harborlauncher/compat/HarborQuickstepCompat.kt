package com.ilieinc.harborlauncher.compat

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import com.ilieinc.harborlauncher.compatlib.ActivityManagerCompat
import com.ilieinc.harborlauncher.compatlib.ActivityOptionsCompat
import com.ilieinc.harborlauncher.compatlib.QuickstepCompatFactory
import com.ilieinc.harborlauncher.compatlib.RemoteTransitionCompat
import com.ilieinc.harborlauncher.compatlib.eleven.QuickstepCompatFactoryVR
import com.ilieinc.harborlauncher.compatlib.fifteen.QuickstepCompatFactoryVV
import com.ilieinc.harborlauncher.compatlib.fourteen.QuickstepCompatFactoryVU
import com.ilieinc.harborlauncher.compatlib.sixteen.QuickstepCompatFactoryVBaklava
import com.ilieinc.harborlauncher.compatlib.ten.QuickstepCompatFactoryVQ
import com.ilieinc.harborlauncher.compatlib.thirteen.QuickstepCompatFactoryVT
import com.ilieinc.harborlauncher.compatlib.twelve.QuickstepCompatFactoryVS

object HarborQuickstepCompat {

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.Q)
    @JvmField
    val ATLEAST_Q: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.R)
    @JvmField
    val ATLEAST_R: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    @JvmField
    val ATLEAST_S: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    @JvmField
    val ATLEAST_T: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    @JvmField
    val ATLEAST_U: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.VANILLA_ICE_CREAM)
    @JvmField
    val ATLEAST_V: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.BAKLAVA)
    @JvmField
    val ATLEAST_BAKLAVA: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA

    @JvmStatic
    val factory: QuickstepCompatFactory by lazy {
        when {
            ATLEAST_BAKLAVA -> QuickstepCompatFactoryVBaklava()
            ATLEAST_V -> QuickstepCompatFactoryVV()
            ATLEAST_U -> QuickstepCompatFactoryVU()
            ATLEAST_T -> QuickstepCompatFactoryVT()
            ATLEAST_S -> QuickstepCompatFactoryVS()
            ATLEAST_R -> QuickstepCompatFactoryVR()
            ATLEAST_Q -> QuickstepCompatFactoryVQ()
            else -> error("Unsupported SDK version")
        }
    }

    @JvmStatic
    val activityManagerCompat: ActivityManagerCompat by lazy { factory.activityManagerCompat }

    @JvmStatic
    val activityOptionsCompat: ActivityOptionsCompat by lazy { factory.activityOptionsCompat }

    @JvmStatic
    val remoteTransitionCompat: RemoteTransitionCompat by lazy { factory.remoteTransitionCompat }
}
