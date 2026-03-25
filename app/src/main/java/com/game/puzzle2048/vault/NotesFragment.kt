package com.game.puzzle2048.vault

import android.graphics.Bitmap
import android.os.Bundle
import android.text.InputType
import android.util.LruCache
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.game.puzzle2048.R
import com.game.puzzle2048.storage.PhotoNoteEntity
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

class NotesFragment : Fragment() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var adapter: NotesAdapter

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val vaultHost get() = requireActivity() as VaultNotesHost
    private val notesService get() = vaultHost.notesService

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_notes, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupUI(view)
        loadNotes()
    }

    private fun setupUI(view: View) {
        recyclerView = view.findViewById(R.id.recyclerNotes)
        emptyView = view.findViewById(R.id.tvEmpty)

        adapter = NotesAdapter(
            onNoteClick = { editNote(it) },
            onNoteLongClick = { confirmDelete(it) },
            loadThumbnail = { note, fileNameMap -> notesService.loadThumbnailBitmap(note.photoId, fileNameMap) },
            scope = scope
        )

        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.setHasFixedSize(true)
        recyclerView.adapter = adapter
    }

    fun loadNotes() {
        if (!isAdded) return
        scope.launch {
            val snapshot = withContext(Dispatchers.IO) { notesService.loadNotes() }
            if (isAdded) {
                adapter.updatePhotoFileNames(snapshot.photoFileNames)
                adapter.submitList(snapshot.notes)
                emptyView.visibility = if (snapshot.notes.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun editNote(note: PhotoNoteEntity) {
        val input = EditText(requireContext()).apply {
            hint = "Описание..."
            setText(note.description ?: "")
            setPadding(64, 32, 64, 16)
            minLines = 3
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF666666.toInt())
        }
        AlertDialog.Builder(requireContext())
            .setTitle("📝 Заметка")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val text = input.text.toString().trim()
                scope.launch {
                    withContext(Dispatchers.IO) { notesService.updateNote(note, text.ifBlank { null }) }
                    if (!isAdded || view == null) return@launch
                    loadNotes()
                    context?.let {
                        Toast.makeText(it, "Заметка сохранена", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun confirmDelete(note: PhotoNoteEntity) {
        AlertDialog.Builder(requireContext())
            .setTitle("Удалить заметку?")
            .setPositiveButton("Удалить") { _, _ ->
                scope.launch(Dispatchers.IO) {
                    notesService.deleteNote(note)
                    withContext(Dispatchers.Main) { loadNotes() }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        if (::adapter.isInitialized) adapter.clearCache()
        scope.cancel()
    }
}

// === NotesAdapter ===

class NotesAdapter(
    private val onNoteClick: (PhotoNoteEntity) -> Unit,
    private val onNoteLongClick: (PhotoNoteEntity) -> Unit,
    private val loadThumbnail: suspend (PhotoNoteEntity, Map<String, String>) -> Bitmap?,
    private val scope: CoroutineScope
) : ListAdapter<PhotoNoteEntity, NotesAdapter.ViewHolder>(NotesDiffCallback()) {

    private val thumbnailCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int = bitmap.byteCount
    }
    private var photoFileNames = mapOf<String, String>()
    private val dateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

    fun clearCache() { thumbnailCache.evictAll() }
    fun updatePhotoFileNames(map: Map<String, String>) { photoFileNames = map }

    class NotesDiffCallback : DiffUtil.ItemCallback<PhotoNoteEntity>() {
        override fun areItemsTheSame(old: PhotoNoteEntity, new: PhotoNoteEntity) = old.id == new.id
        override fun areContentsTheSame(old: PhotoNoteEntity, new: PhotoNoteEntity) = old == new
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val thumb: ImageView = view.findViewById(R.id.ivThumb)
        val tvTimestamp: TextView = view.findViewById(R.id.tvTimestamp)
        val tvLocation: TextView = view.findViewById(R.id.tvLocation)
        val tvDescription: TextView = view.findViewById(R.id.tvDescription)
        var loadJob: Job? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_photo_note, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val note = getItem(position)
        holder.loadJob?.cancel()
        holder.loadJob = null

        holder.tvTimestamp.text = dateFormat.format(Date(note.timestamp))

        if (!note.address.isNullOrBlank()) {
            holder.tvLocation.text = "📍 ${note.address}"
            holder.tvLocation.visibility = View.VISIBLE
        } else if (note.latitude != null && note.longitude != null) {
            holder.tvLocation.text = "📍 ${String.format("%.4f", note.latitude)}, ${String.format("%.4f", note.longitude)}"
            holder.tvLocation.visibility = View.VISIBLE
        } else {
            holder.tvLocation.visibility = View.GONE
        }

        if (!note.description.isNullOrBlank()) {
            holder.tvDescription.text = note.description
            holder.tvDescription.setTextColor(0xFFFFFFFF.toInt())
            holder.tvDescription.visibility = View.VISIBLE
        } else {
            holder.tvDescription.text = "(без описания)"
            holder.tvDescription.setTextColor(0xFF666666.toInt())
            holder.tvDescription.visibility = View.VISIBLE
        }

        // Thumbnail
        holder.thumb.setImageResource(R.drawable.photo_placeholder)
        val cached = thumbnailCache.get(note.photoId)
        if (cached != null) {
            holder.thumb.setImageBitmap(cached)
        } else {
            holder.loadJob = scope.launch {
                try {
                    val bitmap = withContext(Dispatchers.IO) {
                        loadThumbnail(note, photoFileNames)
                    }
                    if (bitmap != null && holder.adapterPosition == position) {
                        thumbnailCache.put(note.photoId, bitmap)
                        holder.thumb.setImageBitmap(bitmap)
                    }
                } catch (_: Exception) {
                }
            }
        }

        holder.itemView.setOnClickListener { onNoteClick(note) }
        holder.itemView.setOnLongClickListener { onNoteLongClick(note); true }
    }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        holder.loadJob?.cancel()
        holder.loadJob = null
    }
}
