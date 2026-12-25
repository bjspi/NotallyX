package com.philkes.notallyx.presentation.view.main

import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.philkes.notallyx.R
import com.philkes.notallyx.databinding.RecyclerOrphanedImageBinding
import com.philkes.notallyx.presentation.format
import com.philkes.notallyx.presentation.view.note.preview.PreviewImageVH
import com.philkes.notallyx.utils.OrphanedImage
import java.util.Date

data class OrphanedImageItem(val image: OrphanedImage, val isSelected: Boolean)

class OrphanedImageAdapter(
    private val onView: (OrphanedImage) -> Unit,
    private val onToggle: (OrphanedImage) -> Unit,
) : ListAdapter<OrphanedImageItem, OrphanedImageAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return ViewHolder(RecyclerOrphanedImageBinding.inflate(inflater, parent, false))
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) =
        holder.bind(getItem(position))

    /** Only the selection changed, so the preview does not flicker. */
    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: List<Any>) {
        if (payloads.isEmpty()) onBindViewHolder(holder, position)
        else holder.bindSelection(getItem(position))
    }

    inner class ViewHolder(private val binding: RecyclerOrphanedImageBinding) :
        RecyclerView.ViewHolder(binding.root) {

        private val preview =
            PreviewImageVH(binding.Preview) { currentImage()?.let { image -> onView(image) } }

        init {
            binding.Selected.setOnClickListener { currentImage()?.let { image -> onToggle(image) } }
        }

        private fun currentImage() = currentList.getOrNull(bindingAdapterPosition)?.image

        fun bind(item: OrphanedImageItem) {
            val context = binding.root.context
            val image = item.image
            preview.bind(image.file)
            binding.NoteNames.text =
                if (image.noteNames.isEmpty()) {
                    context.getString(R.string.orphaned_images_not_attached)
                } else {
                    val names =
                        image.noteNames.joinToString { name ->
                            name.ifEmpty { context.getString(R.string.empty_note) }
                        }
                    context.getString(R.string.orphaned_images_attached, names)
                }
            val size = Formatter.formatShortFileSize(context, image.size)
            binding.Details.text = "$size · ${Date(image.modifiedAt).format()}"
            binding.Preview.root.contentDescription = binding.NoteNames.text
            bindSelection(item)
        }

        fun bindSelection(item: OrphanedImageItem) {
            binding.Selected.isChecked = item.isSelected
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<OrphanedImageItem>() {

        override fun areItemsTheSame(oldItem: OrphanedImageItem, newItem: OrphanedImageItem) =
            oldItem.image.file == newItem.image.file

        override fun areContentsTheSame(oldItem: OrphanedImageItem, newItem: OrphanedImageItem) =
            oldItem == newItem

        override fun getChangePayload(oldItem: OrphanedImageItem, newItem: OrphanedImageItem) =
            if (oldItem.image == newItem.image) newItem.isSelected else null
    }
}
