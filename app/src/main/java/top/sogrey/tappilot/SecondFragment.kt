package top.sogrey.tappilot

import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.Fragment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import kotlinx.coroutines.launch
import top.sogrey.tappilot.data.Repos
import top.sogrey.tappilot.data.model.LoopMode
import top.sogrey.tappilot.data.model.TapPoint
import top.sogrey.tappilot.data.model.TapScript
import top.sogrey.tappilot.databinding.FragmentSecondBinding
import top.sogrey.tappilot.ui.EventEditDialog
import top.sogrey.tappilot.ui.EventListAdapter

/**
 * 脚本编辑页：全局参数 + 事件列表（类型/坐标/排序）。
 */
class SecondFragment : Fragment() {

    private var _binding: FragmentSecondBinding? = null
    private val binding get() = _binding!!

    private var script: TapScript? = null

    /** 编辑中的事件（内存态，保存时整体落库）。 */
    private val points = mutableListOf<TapPoint>()
    private lateinit var adapter: EventListAdapter

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSecondBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val scriptId = arguments?.getLong(ARG_SCRIPT_ID) ?: 0L

        adapter = EventListAdapter(
            onEdit = { index -> editEvent(index) },
            onMoveUp = { index -> moveEvent(index, -1) },
            onMoveDown = { index -> moveEvent(index, +1) },
            onDelete = { index ->
                points.removeAt(index)
                renumber()
                renderEvents()
            },
        )
        binding.recyclerEvents.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerEvents.adapter = adapter

        binding.btnAddEvent.setOnClickListener { editEvent(-1) }
        binding.btnSave.setOnClickListener { save() }
        load(scriptId)
    }

    private fun load(scriptId: Long) {
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = Repos.repository(requireContext()).getScript(scriptId)
            if (loaded == null) {
                Toast.makeText(requireContext(), R.string.edit_load_failed, Toast.LENGTH_SHORT).show()
                findNavController().popBackStack()
                return@launch
            }
            script = loaded
            points.clear()
            points.addAll(loaded.points)
            bindToViews(loaded)
            renderEvents()
        }
    }

    private fun bindToViews(s: TapScript) {
        binding.editName.setText(s.name)
        val radioId = when (s.loopMode) {
            LoopMode.SINGLE -> R.id.radio_single
            LoopMode.SEQUENCE -> R.id.radio_sequence
            LoopMode.INFINITE -> R.id.radio_infinite
        }
        binding.groupLoopMode.check(radioId)
        binding.editLoopCount.setText(s.loopCount.toString())
        binding.editInterval.setText(s.globalIntervalMs.toString())
        binding.editJitterRadius.setText(s.jitterRadiusPx.toString())
        binding.editJitterInterval.setText(s.jitterIntervalMs.toString())
    }

    private fun renderEvents() {
        adapter.submitList(points.toList())
        binding.textEventsEmpty.visibility = if (points.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun renumber() {
        for (i in points.indices) points[i] = points[i].copy(order = i)
    }

    private fun moveEvent(index: Int, delta: Int) {
        val target = index + delta
        if (target < 0 || target >= points.size) return
        points[index] = points[target].also { points[target] = points[index] }
        renumber()
        renderEvents()
    }

    private fun editEvent(index: Int) {
        val current = script ?: return
        val initial = if (index >= 0 && index < points.size) points[index] else null
        EventEditDialog.show(
            context = requireContext(),
            index = index,
            initial = initial,
            defaultDelayMs = current.globalIntervalMs,
        ) { point, idx ->
            if (idx >= 0 && idx < points.size) {
                points[idx] = point.copy(order = idx)
            } else {
                points.add(point.copy(order = points.size))
            }
            renderEvents()
        }
    }

    private fun save() {
        val current = script ?: return
        val name = binding.editName.text?.toString()?.trim().orEmpty()
        if (name.isEmpty()) {
            binding.layoutName.error = getString(R.string.edit_name_hint)
            return
        }
        binding.layoutName.error = null

        val loopMode = when (binding.groupLoopMode.checkedRadioButtonId) {
            R.id.radio_sequence -> LoopMode.SEQUENCE
            R.id.radio_infinite -> LoopMode.INFINITE
            else -> LoopMode.SINGLE
        }

        val updated = current.copy(
            name = name,
            loopMode = loopMode,
            loopCount = binding.editLoopCount.numberOrDefault(current.loopCount.toLong()).toInt(),
            globalIntervalMs = binding.editInterval.numberOrDefault(current.globalIntervalMs),
            jitterRadiusPx = binding.editJitterRadius.numberOrDefault(current.jitterRadiusPx.toLong()).toInt(),
            jitterIntervalMs = binding.editJitterInterval.numberOrDefault(current.jitterIntervalMs),
            points = points.toList(),
        )

        viewLifecycleOwner.lifecycleScope.launch {
            Repos.repository(requireContext()).update(updated)
            Toast.makeText(requireContext(), R.string.edit_saved, Toast.LENGTH_SHORT).show()
            findNavController().popBackStack()
        }
    }

    private fun android.widget.EditText.numberOrDefault(default: Long): Long =
        text?.toString()?.toLongOrNull() ?: default

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val ARG_SCRIPT_ID = "scriptId"
    }
}
