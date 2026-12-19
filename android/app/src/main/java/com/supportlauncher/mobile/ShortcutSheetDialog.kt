package com.supportlauncher.mobile

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.supportlauncher.mobile.databinding.DialogShortcutsSheetBinding
import com.supportlauncher.mobile.databinding.ItemShortcutRowBinding
import com.supportlauncher.mobile.sync.ShortcutBook
import com.supportlauncher.mobile.sync.ShortcutFolder
import com.supportlauncher.mobile.sync.ShortcutHierarchy
import com.supportlauncher.mobile.sync.ShortcutItem

private sealed class ShortcutSheetRow {
    data class Folder(val folder: ShortcutFolder, val totalItemCount: Int) : ShortcutSheetRow()
    data class Item(val item: ShortcutItem, val folderPath: String?) : ShortcutSheetRow()
}

class ShortcutSheetDialog(
    private val context: Context,
    book: ShortcutBook,
    private val onSelectUrl: (String) -> Unit,
) {
    private val hierarchy = ShortcutHierarchy(book)
    private var currentFolderId: String = ""

    fun show() {
        val dialog = BottomSheetDialog(context)
        val binding = DialogShortcutsSheetBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)

        val containerLp = binding.shortcutListContainer.layoutParams
        containerLp.height = (context.resources.displayMetrics.heightPixels * 0.55).toInt().coerceAtLeast(180)
        binding.shortcutListContainer.layoutParams = containerLp

        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true

        lateinit var render: () -> Unit

        val adapter = ShortcutSheetAdapter(
            onFolderClick = { folder ->
                currentFolderId = folder.id
                render()
            },
            onItemClick = { item ->
                dialog.dismiss()
                if (item.url.isNotBlank()) {
                    onSelectUrl(item.url)
                }
            },
        )
        binding.rvShortcuts.layoutManager = LinearLayoutManager(context)
        binding.rvShortcuts.adapter = adapter

        render = {
            val query = binding.etShortcutSearch.text?.toString().orEmpty()
            binding.btnClearShortcutSearch.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE

            if (query.isNotBlank()) {
                val hits = hierarchy.search(query)
                binding.btnShortcutBack.visibility = View.GONE
                binding.tvShortcutBreadcrumb.text = "検索結果 (${hits.size}件)"
                val rows = hits.map { hit ->
                    ShortcutSheetRow.Item(
                        item = hit.item,
                        folderPath = hit.folderPath.ifBlank { null },
                    )
                }
                adapter.submitList(rows)
                binding.tvShortcutEmpty.text = "一致するショートカットがありません"
                binding.tvShortcutEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
            } else {
                val view = hierarchy.viewFolder(currentFolderId)
                currentFolderId = view.currentFolderId
                val hasParent = view.currentFolderId.isNotBlank()
                binding.btnShortcutBack.visibility = if (hasParent) View.VISIBLE else View.GONE
                binding.tvShortcutBreadcrumb.text = if (hasParent) {
                    (listOf("ショートカット") + view.breadcrumbs.map { it.name.ifBlank { "無題のフォルダ" } })
                        .joinToString(" > ")
                } else {
                    "ショートカット"
                }

                val rows = buildList {
                    for (entry in view.folders) {
                        add(ShortcutSheetRow.Folder(entry.folder, entry.totalItemCount))
                    }
                    for (item in view.items) {
                        add(ShortcutSheetRow.Item(item, folderPath = null))
                    }
                }
                adapter.submitList(rows)
                binding.tvShortcutEmpty.text = "このフォルダにショートカットはありません"
                binding.tvShortcutEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
            }
            binding.rvShortcuts.scrollToPosition(0)
        }

        binding.btnShortcutBack.setOnClickListener {
            if (currentFolderId.isNotBlank()) {
                currentFolderId = hierarchy.parentFolderIdOf(currentFolderId)
                render()
            }
        }
        binding.btnShortcutClose.setOnClickListener {
            dialog.dismiss()
        }
        binding.btnClearShortcutSearch.setOnClickListener {
            binding.etShortcutSearch.setText("")
        }
        binding.etShortcutSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                render()
            }
        })

        dialog.onBackPressedDispatcher.addCallback(dialog) {
            if (!binding.etShortcutSearch.text.isNullOrBlank()) {
                binding.etShortcutSearch.setText("")
            } else if (currentFolderId.isNotBlank()) {
                currentFolderId = hierarchy.parentFolderIdOf(currentFolderId)
                render()
            } else {
                dialog.dismiss()
            }
        }

        render()
        dialog.show()
    }
}

private class ShortcutSheetAdapter(
    private val onFolderClick: (ShortcutFolder) -> Unit,
    private val onItemClick: (ShortcutItem) -> Unit,
) : RecyclerView.Adapter<ShortcutSheetAdapter.RowViewHolder>() {

    private var rows: List<ShortcutSheetRow> = emptyList()

    fun submitList(next: List<ShortcutSheetRow>) {
        rows = next
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowViewHolder {
        val binding = ItemShortcutRowBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return RowViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RowViewHolder, position: Int) {
        holder.bind(rows[position])
    }

    override fun getItemCount(): Int = rows.size

    inner class RowViewHolder(
        private val binding: ItemShortcutRowBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(row: ShortcutSheetRow) {
            val ctx = binding.root.context
            when (row) {
                is ShortcutSheetRow.Folder -> {
                    binding.ivShortcutIcon.setImageResource(R.drawable.ic_folder)
                    ImageViewCompat.setImageTintList(
                        binding.ivShortcutIcon,
                        ContextCompat.getColorStateList(ctx, R.color.brand_teal_light),
                    )
                    binding.tvShortcutTitle.text = row.folder.name.ifBlank { "無題のフォルダ" }
                    binding.tvShortcutSubtitle.visibility = View.GONE
                    binding.tvShortcutCount.text = "${row.totalItemCount}件"
                    binding.tvShortcutCount.visibility = View.VISIBLE
                    binding.tvShortcutChevron.visibility = View.VISIBLE
                    binding.root.setOnClickListener { onFolderClick(row.folder) }
                }

                is ShortcutSheetRow.Item -> {
                    binding.ivShortcutIcon.setImageResource(R.drawable.ic_youtube)
                    ImageViewCompat.setImageTintList(
                        binding.ivShortcutIcon,
                        ContextCompat.getColorStateList(ctx, R.color.text_primary),
                    )
                    binding.tvShortcutTitle.text = row.item.title.ifBlank { row.item.url }
                    if (!row.folderPath.isNullOrBlank()) {
                        binding.tvShortcutSubtitle.text = row.folderPath
                        binding.tvShortcutSubtitle.visibility = View.VISIBLE
                    } else {
                        binding.tvShortcutSubtitle.visibility = View.GONE
                    }
                    binding.tvShortcutCount.visibility = View.GONE
                    binding.tvShortcutChevron.visibility = View.GONE
                    binding.root.setOnClickListener { onItemClick(row.item) }
                }
            }
        }
    }
}
