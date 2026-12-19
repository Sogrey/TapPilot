package top.sogrey.tappilot

import android.os.Bundle
import android.util.DisplayMetrics
import android.widget.Toast
import androidx.fragment.app.Fragment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import kotlinx.coroutines.launch
import top.sogrey.tappilot.data.Repos
import top.sogrey.tappilot.data.model.LoopMode
import top.sogrey.tappilot.data.model.TapPoint
import top.sogrey.tappilot.data.model.TapScript
import top.sogrey.tappilot.databinding.FragmentSecondBinding

/**
 * 脚本编辑页：参数编辑 + 点位列表 + 保存。
 * D3 接入悬浮窗选点后，替换"添加屏幕中心点"的临时入口。
 */
class SecondFragment : Fragment() {

    private var _binding: FragmentSecondBinding? = null
    private val binding get() = _binding!!

    private var script: TapScript? = null

    /** 编辑中的点位（内存态，保存时整体落库）。 */
    private val points = mutableListOf<TapPoint>()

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
        binding.btnSave.setOnClickListener { save() }
        binding.btnAddCenter.setOnClickListener { addCenterPoint() }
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
            renderPoints()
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
        binding.editPress.setText(s.pressDurationMs.toString())
        binding.editJitterRadius.setText(s.jitterRadiusPx.toString())
        binding.editJitterInterval.setText(s.jitterIntervalMs.toString())
    }

    private fun renderPoints() {
        binding.textPointsTitle.text = getString(R.string.edit_points) + " (${points.size})"
        binding.textPoints.text = if (points.isEmpty()) {
            getString(R.string.edit_points_empty)
        } else {
            points.mapIndexed { index, p ->
                getString(R.string.edit_point_line, index + 1, p.x, p.y, p.delayMs)
            }.joinToString("\n")
        }
    }

    private fun addCenterPoint() {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        requireActivity().windowManager.defaultDisplay.getRealMetrics(dm)
        points.add(
            TapPoint(
                order = points.size,
                x = dm.widthPixels / 2f,
                y = dm.heightPixels / 2f,
                delayMs = script?.globalIntervalMs ?: 800,
            )
        )
        renderPoints()
        Toast.makeText(requireContext(), R.string.edit_point_added, Toast.LENGTH_SHORT).show()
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
            pressDurationMs = binding.editPress.numberOrDefault(current.pressDurationMs),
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
