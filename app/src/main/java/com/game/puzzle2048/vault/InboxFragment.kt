package com.game.puzzle2048.vault

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.LruCache
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.game.puzzle2048.R
import com.game.puzzle2048.storage.IncomingPhotoEntity
import kotlinx.coroutines.*
import java.util.*

class InboxFragment : Fragment() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var adapter: InboxAdapter

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val vaultHost get() = requireActivity() as VaultInboxHost
    private val inboxService get() = vaultHost.inboxService
    private val photoViewer by lazy { VaultPhotoViewer(this) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_inbox, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupUI(view)
        loadPhotos()
    }

    private fun setupUI(view: View) {
        recyclerView = view.findViewById(R.id.recyclerInbox)
        emptyView = view.findViewById(R.id.tvEmpty)
        swipeRefresh = view.findViewById(R.id.swipeRefresh)

        adapter = InboxAdapter(
            onPhotoClick = { viewPhoto(it) },
            onPhotoLongClick = { confirmDelete(it) },
            loadThumbnail = { photo -> inboxService.loadThumbnailBitmap(photo.fileName) },
            scope = scope
        )

        recyclerView.layoutManager = GridLayoutManager(requireContext(), 3)
        recyclerView.setHasFixedSize(true)
        recyclerView.setItemViewCacheSize(20)
        recyclerView.itemAnimator = null
        recyclerView.adapter = adapter

        swipeRefresh.setColorSchemeColors(0xFF1E88E5.toInt())
        swipeRefresh.setOnRefreshListener { pollAndRefresh() }
    }

    private fun pollAndRefresh() {
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { inboxService.pollUpdates() }
                    ?: run {
                        swipeRefresh.isRefreshing = false
                        return@launch
                    }
                if (result.wipeRequested) {
                    swipeRefresh.isRefreshing = false
                    return@launch
                }
                val count = result.downloadedCount
                if (count > 0 && isAdded) {
                    context?.let {
                        Toast.makeText(it, "📥 Получено: $count", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Exception) {}
            loadPhotos()
            swipeRefresh.isRefreshing = false
        }
    }

    fun loadPhotos() {
        if (!isAdded) return
        scope.launch {
            val photos = withContext(Dispatchers.IO) { inboxService.loadPhotos() }
            if (isAdded) {
                adapter.submitList(photos)
                emptyView.visibility = if (photos.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun viewPhoto(photo: IncomingPhotoEntity) {
        if (!vaultHost.hasMasterKey) return

        scope.launch {
            try {
                val decrypted = withContext(Dispatchers.IO) {
                    inboxService.loadDecryptedPhotoBytes(photo.fileName)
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
                photoViewer.show(
                    bitmap = bitmap,
                    overlayText = photo.caption,
                    overlayTextSizeSp = 15f,
                    overlayBackgroundColor = 0xAA111A23.toInt(),
                    overlayBold = true
                )
            } catch (e: Exception) {
                context?.let {
                    Toast.makeText(it, "Ошибка расшифровки", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun confirmDelete(photo: IncomingPhotoEntity) {
        AlertDialog.Builder(requireContext())
            .setTitle("Удалить фото?")
            .setPositiveButton("Удалить") { _, _ ->
                scope.launch(Dispatchers.IO) {
                    inboxService.deletePhoto(photo)
                    withContext(Dispatchers.Main) { loadPhotos() }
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

// === InboxAdapter ===

class InboxAdapter(
    private val onPhotoClick: (IncomingPhotoEntity) -> Unit,
    private val onPhotoLongClick: (IncomingPhotoEntity) -> Unit,
    private val loadThumbnail: suspend (IncomingPhotoEntity) -> Bitmap?,
    private val scope: CoroutineScope
) : ListAdapter<IncomingPhotoEntity, InboxAdapter.ViewHolder>(InboxDiffCallback()) {

    private val thumbnailCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int = bitmap.byteCount
    }

    fun clearCache() { thumbnailCache.evictAll() }

    class InboxDiffCallback : DiffUtil.ItemCallback<IncomingPhotoEntity>() {
        override fun areItemsTheSame(old: IncomingPhotoEntity, new: IncomingPhotoEntity) = old.id == new.id
        override fun areContentsTheSame(old: IncomingPhotoEntity, new: IncomingPhotoEntity) = old == new
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val thumbnail: ImageView = view.findViewById(R.id.ivThumbnail)
        val caption: TextView = view.findViewById(R.id.tvCaption)
        var loadJob: Job? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_inbox_photo, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val photo = getItem(position)
        holder.loadJob?.cancel()
        holder.loadJob = null
        holder.thumbnail.setImageResource(R.drawable.photo_placeholder)
        holder.caption.text = photo.caption
        holder.caption.visibility = if (photo.caption.isNullOrBlank()) View.GONE else View.VISIBLE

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
