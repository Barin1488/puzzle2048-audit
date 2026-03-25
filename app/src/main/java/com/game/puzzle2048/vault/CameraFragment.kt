package com.game.puzzle2048.vault

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.LruCache
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.game.puzzle2048.App
import com.game.puzzle2048.R
import com.game.puzzle2048.camera.PhotoEditorActivity
import com.game.puzzle2048.camera.VaultCameraActivity
import com.game.puzzle2048.storage.PhotoEntity
import kotlinx.coroutines.*
import java.util.*

class CameraFragment : Fragment() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var adapter: PhotoAdapter
    private lateinit var selectionBar: LinearLayout
    private lateinit var tvSelectionCount: TextView

    private var isSelectionMode = false
    private val selectedIds = mutableSetOf<String>()

    private val importQueue = mutableListOf<Uri>()
    private var importTotal = 0
    private var importDone = 0

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val vaultHost get() = requireActivity() as VaultCameraHost
    private val photoService get() = vaultHost.photoService
    private val importService get() = vaultHost.importService
    private val photoViewer by lazy { VaultPhotoViewer(this) }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isNotEmpty()) importPhotos(uris)
    }

    private val editorLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        importDone++
        processNextImport()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_camera, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupUI(view)
        loadPhotos()
    }

    private fun setupUI(view: View) {
        recyclerView = view.findViewById(R.id.recyclerPhotos)
        emptyView = view.findViewById(R.id.tvEmpty)
        swipeRefresh = view.findViewById(R.id.swipeRefresh)
        selectionBar = view.findViewById(R.id.selectionBar)
        tvSelectionCount = view.findViewById(R.id.tvSelectionCount)

        view.findViewById<View>(R.id.btnDeleteSelected).setOnClickListener { deleteSelected() }
        view.findViewById<View>(R.id.btnRetrySelected).setOnClickListener { retrySelected() }
        view.findViewById<View>(R.id.btnCancelSelection).setOnClickListener { exitSelectionMode() }

        adapter = PhotoAdapter(
            onPhotoClick = { photo ->
                if (isSelectionMode) toggleSelection(photo) else viewPhoto(photo)
            },
            onPhotoLongClick = { photo ->
                if (!isSelectionMode) {
                    enterSelectionMode()
                    toggleSelection(photo)
                } else {
                    showPhotoOptions(photo)
                }
            },
            loadThumbnail = { photo -> photoService.loadThumbnailBitmap(photo.fileName) },
            scope = scope,
            selectedIds = selectedIds,
            isSelectionMode = { isSelectionMode }
        )

        recyclerView.layoutManager = GridLayoutManager(requireContext(), 3)
        recyclerView.setHasFixedSize(true)
        recyclerView.setItemViewCacheSize(20)
        recyclerView.itemAnimator = null
        recyclerView.adapter = adapter

        swipeRefresh.setColorSchemeColors(0xFF1E88E5.toInt())
        swipeRefresh.setOnRefreshListener {
            scope.launch {
                withContext(Dispatchers.IO) { vaultHost.syncController.syncPendingPhotos() }
                loadPhotos()
                swipeRefresh.isRefreshing = false
            }
        }

        view.findViewById<View>(R.id.fabCamera).setOnClickListener {
            startActivity(Intent(requireContext(), VaultCameraActivity::class.java))
        }

        view.findViewById<View>(R.id.btnImport).setOnClickListener {
            importLauncher.launch("image/*")
        }
    }

    fun handleBackPress(): Boolean {
        if (isSelectionMode) {
            exitSelectionMode()
            return true
        }
        return false
    }

    // === Multi-select ===

    private fun enterSelectionMode() {
        isSelectionMode = true
        selectedIds.clear()
        selectionBar.visibility = View.VISIBLE
        updateSelectionCount()
        adapter.notifyDataSetChanged()
    }

    private fun exitSelectionMode() {
        isSelectionMode = false
        selectedIds.clear()
        selectionBar.visibility = View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun toggleSelection(photo: PhotoEntity) {
        if (selectedIds.contains(photo.id)) selectedIds.remove(photo.id)
        else selectedIds.add(photo.id)
        updateSelectionCount()
        val pos = adapter.currentList.indexOfFirst { it.id == photo.id }
        if (pos >= 0) adapter.notifyItemChanged(pos)
        if (selectedIds.isEmpty()) exitSelectionMode()
    }

    private fun updateSelectionCount() {
        tvSelectionCount.text = "Выбрано: ${selectedIds.size}"
    }

    private fun deleteSelected() {
        if (selectedIds.isEmpty()) return
        AlertDialog.Builder(requireContext())
            .setTitle("Удалить выбранные?")
            .setMessage("Будет удалено ${selectedIds.size} фото")
            .setPositiveButton("Удалить") { _, _ ->
                scope.launch(Dispatchers.IO) {
                    photoService.deletePhotos(selectedIds.toList())
                    withContext(Dispatchers.Main) {
                        exitSelectionMode()
                        loadPhotos()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun retrySelected() {
        if (selectedIds.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            photoService.retryPhotos(selectedIds.toList())
            withContext(Dispatchers.Main) {
                exitSelectionMode()
                loadPhotos()
            }
        }
    }

    // === Import from gallery ===

    private fun importPhotos(uris: List<Uri>) {
        if (!vaultHost.hasMasterKey) return
        importQueue.clear()
        importQueue.addAll(uris)
        importTotal = uris.size
        importDone = 0
        Toast.makeText(requireContext(), "Импорт ${uris.size} фото — откроется редактор", Toast.LENGTH_SHORT).show()
        processNextImport()
    }

    private fun processNextImport() {
        if (importQueue.isEmpty()) {
            if (importDone > 0) {
                context?.let {
                    Toast.makeText(it, "✅ Импортировано: $importDone / $importTotal", Toast.LENGTH_SHORT).show()
                }
                loadPhotos()
                scope.launch(Dispatchers.IO) { vaultHost.syncController.syncPendingPhotos() }
            }
            return
        }

        val uri = importQueue.removeAt(0)
        val ctx = requireContext()
        scope.launch {
            try {
                val photoBytes = withContext(Dispatchers.IO) { importService.prepareImportedPhoto(uri) }
                if (photoBytes != null) {
                    PhotoEditorActivity.pendingPhotoBytes = photoBytes
                    PhotoEditorActivity.pendingLocation = null
                    PhotoEditorActivity.pendingAddress = null
                    editorLauncher.launch(Intent(ctx, PhotoEditorActivity::class.java))
                } else {
                    importDone++
                    processNextImport()
                }
            } catch (e: Exception) {
                importDone++
                processNextImport()
            }
        }
    }

    // === Gallery ===

    fun loadPhotos() {
        if (!isAdded) return
        scope.launch {
            val photos = withContext(Dispatchers.IO) { photoService.loadPhotos() }
            if (isAdded) {
                adapter.submitList(photos)
                emptyView.visibility = if (photos.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun viewPhoto(photo: PhotoEntity) {
        if (!vaultHost.hasMasterKey) return

        scope.launch {
            try {
                val decrypted = withContext(Dispatchers.IO) {
                    photoService.loadDecryptedPhotoBytes(photo.fileName)
                }
                if (decrypted == null) {
                    context?.let {
                        Toast.makeText(it, "Файл не найден", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val bitmap = BitmapFactory.decodeByteArray(decrypted, 0, decrypted.size)
                Arrays.fill(decrypted, 0)
                if (!isAdded || view == null) {
                    bitmap?.recycle()
                    return@launch
                }
                if (bitmap == null) {
                    context?.let {
                        Toast.makeText(it, "Не удалось открыть изображение", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                photoViewer.show(bitmap = bitmap, overlayText = photo.description)
            } catch (e: Exception) {
                context?.let {
                    Toast.makeText(it, "Ошибка расшифровки", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showPhotoOptions(photo: PhotoEntity) {
        val options = mutableListOf<String>()
        if (photo.status == "failed" || photo.status == "pending") {
            options.add("Повторить отправку")
        }
        val noteLabel = if (photo.description.isNullOrBlank()) "📝 Добавить заметку" else "📝 Редактировать заметку"
        options.add(noteLabel)
        options.add("Удалить с телефона")

        AlertDialog.Builder(requireContext())
            .setTitle("Фото")
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "Повторить отправку" -> retryUpload(photo)
                    noteLabel -> showEditNote(photo)
                    "Удалить с телефона" -> deletePhoto(photo)
                }
            }
            .show()
    }

    private fun showEditNote(photo: PhotoEntity) {
        val input = EditText(requireContext()).apply {
            hint = "Заметка к фото..."
            setText(photo.description ?: "")
            setPadding(64, 32, 64, 16)
            minLines = 3
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        AlertDialog.Builder(requireContext())
            .setTitle("📝 Заметка")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val text = input.text.toString().trim()
                scope.launch {
                    withContext(Dispatchers.IO) {
                        photoService.updatePhotoNote(photo, text.ifBlank { null })
                    }
                    if (!isAdded || view == null) return@launch
                    loadPhotos()
                    context?.let {
                        Toast.makeText(it, "Заметка сохранена", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun retryUpload(photo: PhotoEntity) {
        scope.launch(Dispatchers.IO) {
            photoService.retryPhotos(listOf(photo.id))
            withContext(Dispatchers.Main) { loadPhotos() }
        }
    }

    private fun deletePhoto(photo: PhotoEntity) {
        scope.launch(Dispatchers.IO) {
            photoService.deletePhoto(photo)
            withContext(Dispatchers.Main) { loadPhotos() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) {
            val act = vaultHost
            scope.launch {
                withContext(Dispatchers.IO) { act.syncController.syncPendingPhotos() }
                loadPhotos()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        if (::adapter.isInitialized) adapter.clearCache()
        scope.cancel()
    }
}

// === PhotoAdapter с DiffUtil + зашифрованные миниатюры + мультивыбор ===

class PhotoAdapter(
    private val onPhotoClick: (PhotoEntity) -> Unit,
    private val onPhotoLongClick: (PhotoEntity) -> Unit,
    private val loadThumbnail: suspend (PhotoEntity) -> Bitmap?,
    private val scope: CoroutineScope,
    private val selectedIds: Set<String>,
    private val isSelectionMode: () -> Boolean
) : ListAdapter<PhotoEntity, PhotoAdapter.ViewHolder>(PhotoDiffCallback()) {

    private val thumbnailCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int = bitmap.byteCount
    }

    fun clearCache() { thumbnailCache.evictAll() }

    class PhotoDiffCallback : DiffUtil.ItemCallback<PhotoEntity>() {
        override fun areItemsTheSame(oldItem: PhotoEntity, newItem: PhotoEntity) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: PhotoEntity, newItem: PhotoEntity) = oldItem == newItem
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val thumbnail: ImageView = view.findViewById(R.id.ivThumbnail)
        val status: TextView = view.findViewById(R.id.tvStatus)
        val checkbox: CheckBox = view.findViewById(R.id.cbSelect)
        var loadJob: Job? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_photo, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val photo = getItem(position)
        holder.loadJob?.cancel()
        holder.loadJob = null

        holder.status.text = when (photo.status) {
            "delivered" -> "✅"; "sent" -> "📤"; "sending" -> "⏳"
            "pending" -> "🕐"; "failed" -> "❌"; else -> ""
        }

        if (isSelectionMode()) {
            holder.checkbox.visibility = View.VISIBLE
            holder.checkbox.isChecked = selectedIds.contains(photo.id)
        } else {
            holder.checkbox.visibility = View.GONE
            holder.checkbox.isChecked = false
        }

        holder.thumbnail.setImageResource(R.drawable.photo_placeholder)
        val cached = thumbnailCache.get(photo.id)
        if (cached != null) {
            holder.thumbnail.setImageBitmap(cached)
        } else {
            holder.loadJob = scope.launch {
                try {
                    val bitmap = withContext(Dispatchers.IO) { loadThumbnail(photo) }
                    if (bitmap != null && holder.adapterPosition == position) {
                        thumbnailCache.put(photo.id, bitmap)
                        holder.thumbnail.setImageBitmap(bitmap)
                    }
                } catch (_: Exception) {
                }
            }
        }

        holder.itemView.setOnClickListener { onPhotoClick(photo) }
        holder.itemView.setOnLongClickListener { onPhotoLongClick(photo); true }
    }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        holder.loadJob?.cancel()
        holder.loadJob = null
    }
}
