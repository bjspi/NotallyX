package com.philkes.notallyx.presentation.viewmodel.main

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.philkes.notallyx.R
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.presentation.getQuantityString
import com.philkes.notallyx.presentation.showToast
import com.philkes.notallyx.utils.OrphanedImage
import com.philkes.notallyx.utils.deleteOrphanedImages
import com.philkes.notallyx.utils.findOrphanedImages
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OrphanedImagesViewModel(private val app: Application) : AndroidViewModel(app) {

    /** Null while they are being searched. */
    val images: StateFlow<List<OrphanedImage>?>
        field = MutableStateFlow<List<OrphanedImage>?>(null)

    val selected: StateFlow<Set<File>>
        field = MutableStateFlow<Set<File>>(emptySet())

    init {
        viewModelScope.launch { search() }
    }

    fun toggle(image: OrphanedImage) {
        val files = selected.value
        selected.value = if (image.file in files) files - image.file else files + image.file
    }

    fun toggleAll() {
        val all = images.value.orEmpty().mapTo(HashSet()) { it.file }
        selected.value = if (selected.value == all) emptySet() else all
    }

    fun deleteSelected() {
        val files = selected.value
        selected.value = emptySet()
        viewModelScope.launch {
            val count =
                withContext(Dispatchers.IO) { app.deleteOrphanedImages(getDatabase(), files) }
            search()
            app.showToast(app.getQuantityString(R.plurals.orphaned_images_deleted, count))
        }
    }

    private suspend fun search() {
        images.value =
            withContext(Dispatchers.IO) {
                app.findOrphanedImages(getDatabase().getBaseNoteDao().getAll())
            }
    }

    private suspend fun getDatabase() = NotallyDatabase.getDatabase(app).filterNotNull().first()
}
