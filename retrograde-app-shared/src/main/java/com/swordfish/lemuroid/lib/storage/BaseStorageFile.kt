package com.swordfish.lemuroid.lib.storage

import android.net.Uri
import com.swordfish.lemuroid.lib.library.SystemID

data class BaseStorageFile(
    val name: String,
    val size: Long,
    val uri: Uri,
    val path: String? = null,
    val managedArcadeSystem: SystemID? = null,
) {
    val extension: String
        get() = name.substringAfterLast('.', "")

    val extensionlessName: String
        get() = name.substringBeforeLast('.', "")
}
