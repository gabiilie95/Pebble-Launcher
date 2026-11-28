package com.ilieinc.harborlauncher.data.iconoverride

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.android.launcher3.util.ComponentKey
import com.ilieinc.harborlauncher.icons.picker.IconPickerItem

@Entity
data class IconOverride(
    @PrimaryKey val target: ComponentKey,
    @Embedded val iconPickerItem: IconPickerItem,
)
