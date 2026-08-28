package com.henry.htmlshell

import android.net.Uri
import android.webkit.ValueCallback
import androidx.lifecycle.ViewModel
import java.io.File

/**
 * Holds the pending WebView file-chooser callback across the Camera / picker trip.
 * Survives activity recreation (config change or system-initiated recreate).
 * Never cleared on pause/stop — only explicitly by the result handlers.
 */
class FileChooserStateViewModel : ViewModel() {

    var pendingCallback: ValueCallback<Array<Uri>>? = null
    var pendingPhotoUri: Uri? = null
    var pendingPhotoFile: File? = null
}
