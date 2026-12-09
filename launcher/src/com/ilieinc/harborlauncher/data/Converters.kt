package com.ilieinc.harborlauncher.data

import androidx.room.TypeConverter
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.util.ComponentKey
import com.ilieinc.harborlauncher.data.folder.FolderItemEntity

class Converters {

    @TypeConverter
    fun fromComponentKey(value: ComponentKey?) = value?.toString()

    @TypeConverter
    fun toComponentKey(value: String?) = value?.let { ComponentKey.fromString(it) }
}

fun AppInfo.toEntity(folderId: Int): FolderItemEntity {
    return FolderItemEntity(
        folderId = folderId,
        componentKey = Converters().fromComponentKey(this.toComponentKey()),
    )
}
