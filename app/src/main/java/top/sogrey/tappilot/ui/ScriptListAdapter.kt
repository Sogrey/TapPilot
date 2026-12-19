package top.sogrey.tappilot.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.model.LoopMode
import top.sogrey.tappilot.data.model.TapScript
import top.sogrey.tappilot.databinding.ItemScriptBinding

/**
 * 首页脚本列表适配器。点位数量由 Fragment 异步补充后调用 [setPointCount] 刷新。
 */
class ScriptListAdapter(
    private val onStart: (TapScript) -> Unit,
    private val onEdit: (TapScript) -> Unit,
    private val onDelete: (TapScript) -> Unit,
) : ListAdapter<TapScript, ScriptListAdapter.Holder>(Diff) {

    /** 脚本 id -> 点位数，由 Fragment 异步补齐。 */
    private val pointCounts = mutableMapOf<Long, Int>()

    fun setPointCount(id: Long, count: Int) {
        pointCounts[id] = count
        val index = currentList.indexOfFirst { it.id == id }
        if (index >= 0) notifyItemChanged(index)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemScriptBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    inner class Holder(private val binding: ItemScriptBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(script: TapScript) {
            val ctx = binding.root.context
            binding.textScriptName.text = script.name
            binding.textLoopMode.text = script.loopMode.label

            val points = pointCounts[script.id] ?: script.points.size
            val loops = when (script.loopMode) {
                LoopMode.INFINITE -> ctx.getString(R.string.script_loop_infinite)
                else -> ctx.getString(R.string.script_loop_count, script.loopCount)
            }
            binding.textSummary.text = ctx.getString(
                R.string.script_summary, points, loops, script.globalIntervalMs
            )

            binding.btnStart.setOnClickListener { onStart(script) }
            binding.btnStart.isEnabled = points > 0
            binding.btnDelete.setOnClickListener { onDelete(script) }
            binding.root.setOnClickListener { onEdit(script) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<TapScript>() {
        override fun areItemsTheSame(oldItem: TapScript, newItem: TapScript) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: TapScript, newItem: TapScript) = oldItem == newItem
    }
}
