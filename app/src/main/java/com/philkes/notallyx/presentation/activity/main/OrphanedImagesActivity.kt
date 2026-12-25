package com.philkes.notallyx.presentation.activity.main

import android.app.Dialog
import android.os.Bundle
import android.text.format.Formatter
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.philkes.notallyx.R
import com.philkes.notallyx.databinding.ActivityOrphanedImagesBinding
import com.philkes.notallyx.databinding.RecyclerImageBinding
import com.philkes.notallyx.presentation.activity.LockedActivity
import com.philkes.notallyx.presentation.add
import com.philkes.notallyx.presentation.collectIn
import com.philkes.notallyx.presentation.getQuantityString
import com.philkes.notallyx.presentation.setCancelButton
import com.philkes.notallyx.presentation.view.main.OrphanedImageAdapter
import com.philkes.notallyx.presentation.view.main.OrphanedImageItem
import com.philkes.notallyx.presentation.view.note.image.ImageVH
import com.philkes.notallyx.presentation.viewmodel.main.OrphanedImagesViewModel
import com.philkes.notallyx.utils.OrphanedImage
import java.io.File
import kotlinx.coroutines.flow.combine
import org.koin.androidx.viewmodel.ext.android.viewModel

/** Shows the images no note uses anymore and deletes the selected ones. */
class OrphanedImagesActivity : LockedActivity<ActivityOrphanedImagesBinding>() {

    private val model: OrphanedImagesViewModel by viewModel()
    private val adapter by lazy { OrphanedImageAdapter(::view, model::toggle) }
    private var fullscreenImage: Dialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOrphanedImagesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        configureEdgeToEdgeInsets()

        binding.Toolbar.setNavigationOnClickListener { finish() }
        val selectAll =
            binding.Toolbar.menu.add(R.string.select_all, R.drawable.select_all) {
                model.toggleAll()
            }
        binding.MainListView.layoutManager = GridLayoutManager(this, COLUMNS)
        binding.MainListView.adapter = adapter
        binding.Delete.setOnClickListener { confirmDelete() }

        combine(model.images, model.selected, ::Pair).collectIn(this) { (images, selected) ->
            selectAll.isVisible = !images.isNullOrEmpty()
            show(images, selected)
        }
    }

    override fun onDestroy() {
        fullscreenImage?.dismiss()
        super.onDestroy()
    }

    private fun show(images: List<OrphanedImage>?, selected: Set<File>) {
        val hasImages = !images.isNullOrEmpty()
        binding.Searching.isVisible = images == null
        binding.EmptyView.isVisible = images?.isEmpty() == true
        binding.Summary.isVisible = hasImages
        binding.Explanation.isVisible = hasImages
        binding.Delete.isVisible = hasImages
        adapter.submitList(images.orEmpty().map { OrphanedImageItem(it, it.file in selected) })
        if (images == null) return
        binding.Summary.text = describe(R.plurals.orphaned_images_count, images)
        val selectedImages = images.filter { it.file in selected }
        binding.Delete.isEnabled = selectedImages.isNotEmpty()
        binding.Delete.text =
            if (selectedImages.isEmpty()) getString(R.string.delete)
            else describe(R.plurals.orphaned_images_delete, selectedImages)
    }

    private fun describe(pluralsId: Int, images: List<OrphanedImage>): String {
        val size = Formatter.formatShortFileSize(this, images.sumOf { it.size })
        return getQuantityString(pluralsId, images.size, size)
    }

    private fun confirmDelete() {
        MaterialAlertDialogBuilder(this)
            .setTitle(binding.Delete.text)
            .setMessage(R.string.orphaned_images_delete_message)
            .setPositiveButton(R.string.delete) { _, _ -> model.deleteSelected() }
            .setCancelButton()
            .show()
    }

    private fun view(image: OrphanedImage) {
        val imageBinding = RecyclerImageBinding.inflate(layoutInflater)
        ImageVH(imageBinding).bind(image.file)
        fullscreenImage =
            Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
                setContentView(imageBinding.root)
                setOnDismissListener { imageBinding.SSIV.recycle() }
                show()
            }
    }

    private fun configureEdgeToEdgeInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    companion object {
        private const val COLUMNS = 2
    }
}
