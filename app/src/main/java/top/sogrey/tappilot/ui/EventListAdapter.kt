package top.sogrey.tappilot.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import top.sogrey.tappilot.data.model.TapPoint
import top.sogrey.tappilot.data.model.summary
import top.sogrey.tappilot.databinding.ItemEventBinding

/** 事件列表适配器：条目点击=编辑，附上移/下移/删除。 */
class EventListAdapter(
    private val onEdit: (Int) -> Unit,
    private val onMoveUp: (Int) -> Unit,
    private val onMoveDown: (Int) -> Unit,
    private val onDelete: (Int) -> Unit,
) : ListAdapter<TapPoint, EventListAdapter.Holder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemEventBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position), position)

    inner class Holder(private val binding: ItemEventBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(point: TapPoint, position: Int) {
            binding.textEventOrder.text = (position + 1).toString()
            binding.textEventSummary.text = point.summary() + "  延时 ${point.delayMs}ms"

            binding.root.setOnClickListener { onEdit(position) }
            binding.imgEventUp.setOnClickListener { onMoveUp(position) }
            binding.imgEventUp.isEnabled = position > 0
            binding.imgEventDown.setOnClickListener { onMoveDown(position) }
            binding.imgEventDown.isEnabled = position < itemCount - 1
            binding.imgEventDelete.setOnClickListener { onDelete(position) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<TapPoint>() {
        override fun areItemsTheSame(oldItem: TapPoint, newItem: TapPoint) =
            oldItem.order == newItem.order && oldItem.x == newItem.x && oldItem.y == newItem.y

        override fun areContentsTheSame(oldItem: TapPoint, newItem: TapPoint) = oldItem == newItem
    }
}
