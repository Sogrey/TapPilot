package top.sogrey.tappilot

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import kotlinx.coroutines.launch
import top.sogrey.tappilot.data.Repos
import top.sogrey.tappilot.data.ScriptRepository
import top.sogrey.tappilot.data.model.LoopMode
import top.sogrey.tappilot.data.model.TapPoint
import top.sogrey.tappilot.data.model.TapScript
import top.sogrey.tappilot.databinding.FragmentFirstBinding
import top.sogrey.tappilot.permissions.Permissions
import top.sogrey.tappilot.service.TapPilotService
import top.sogrey.tappilot.ui.ScriptListAdapter

/**
 * 首页：权限状态 + 脚本列表 + 手势自检。
 * 列表数据来自 Room，Flow 驱动刷新。
 */
class FirstFragment : Fragment() {

    private var _binding: FragmentFirstBinding? = null
    private val binding get() = _binding!!

    private lateinit var repo: ScriptRepository
    private lateinit var adapter: ScriptListAdapter
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentFirstBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        repo = Repos.repository(requireContext())

        adapter = ScriptListAdapter(
            onStart = ::startScript,
            onEdit = { script ->
                findNavController().navigate(
                    R.id.action_FirstFragment_to_SecondFragment,
                    bundleOf(SecondFragment.ARG_SCRIPT_ID to script.id),
                )
            },
            onDelete = ::confirmDelete,
        )
        binding.recyclerScripts.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerScripts.adapter = adapter

        binding.textAccState.setOnClickListener { Permissions.openAccessibilitySettings(requireContext()) }
        binding.textOverlayState.setOnClickListener { Permissions.openOverlaySettings(requireContext()) }
        binding.btnSelftest.setOnClickListener { startSelfTest() }

        observeScripts()
    }

    private fun observeScripts() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repo.observeScripts().collect { scripts ->
                    adapter.submitList(scripts)
                    binding.textEmpty.visibility = if (scripts.isEmpty()) View.VISIBLE else View.GONE
                    scripts.forEach { script ->
                        launch { adapter.setPointCount(script.id, repo.pointCount(script.id)) }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionState()
    }

    private fun startScript(script: TapScript) {
        val service = TapPilotService.instance
        if (service == null) {
            Toast.makeText(requireContext(), R.string.selftest_no_service, Toast.LENGTH_SHORT).show()
            return
        }
        if (service.scriptRunner.isRunning) {
            Toast.makeText(requireContext(), R.string.selftest_runner_busy, Toast.LENGTH_SHORT).show()
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val full = repo.getScript(script.id)
            if (full == null || full.points.isEmpty()) {
                Toast.makeText(requireContext(), R.string.script_no_points, Toast.LENGTH_SHORT).show()
                return@launch
            }
            service.scriptRunner.start(full)
            Toast.makeText(requireContext(), getString(R.string.script_running, full.name), Toast.LENGTH_SHORT).show()
            // 启动脚本后退到后台，交由悬浮球控制（悬浮窗未授权时仍可回应用内停止）
            val hub = top.sogrey.tappilot.overlay.FloatHubController.get(requireContext())
            if (!top.sogrey.tappilot.permissions.Permissions.canDrawOverlays(requireContext())) {
                top.sogrey.tappilot.permissions.Permissions.openOverlaySettings(requireContext())
            } else {
                hub.show()
                requireActivity().moveTaskToBack(true)
            }
        }
    }

    private fun confirmDelete(script: TapScript) {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.script_delete_title)
            .setMessage(getString(R.string.script_delete_msg, script.name))
            .setPositiveButton(R.string.delete) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    repo.delete(script.id)
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.script_deleted, script.name),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** D1 最小闭环：ScriptRunner → GesturePlayer → dispatchGesture 全链路自检。 */
    private fun startSelfTest() {
        val service = TapPilotService.instance
        if (service == null) {
            Toast.makeText(requireContext(), R.string.selftest_no_service, Toast.LENGTH_SHORT).show()
            return
        }
        if (service.scriptRunner.isRunning) {
            Toast.makeText(requireContext(), R.string.selftest_runner_busy, Toast.LENGTH_SHORT).show()
            return
        }

        Toast.makeText(requireContext(), R.string.selftest_started, Toast.LENGTH_SHORT).show()

        requireActivity().moveTaskToBack(true)
        mainHandler.postDelayed({
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            requireActivity().windowManager.defaultDisplay.getRealMetrics(dm)
            val script = TapScript(
                name = "自检",
                loopMode = LoopMode.SEQUENCE,
                loopCount = 5,
                globalIntervalMs = 600,
                pressDurationMs = 50,
                points = listOf(
                    // 0.69H 大致对应常见拨号/计算器键盘的中间数字键位置
                    TapPoint(order = 0, x = dm.widthPixels * 0.5f, y = dm.heightPixels * 0.69f, delayMs = 500)
                ),
            )
            service.scriptRunner.start(script)
        }, DELAY_BEFORE_START_MS)
    }

    private fun refreshPermissionState() {
        val ctx = requireContext()

        val accGranted = Permissions.isAccessibilityServiceEnabled(ctx)
        binding.textAccState.setStatus(
            labelRes = R.string.perm_accessibility,
            granted = accGranted,
        )

        val overlayGranted = Permissions.canDrawOverlays(ctx)
        binding.textOverlayState.setStatus(
            labelRes = R.string.perm_overlay,
            granted = overlayGranted,
        )
    }

    private fun TextView.setStatus(labelRes: Int, granted: Boolean) {
        text = getString(
            R.string.perm_state_fmt,
            getString(labelRes),
            getString(if (granted) R.string.perm_granted else R.string.perm_denied_short),
        )
        setTextColor(
            ContextCompat.getColor(
                context,
                if (granted) R.color.perm_ok else R.color.perm_warn
            )
        )
    }

    override fun onDestroyView() {
        super.onDestroyView()
        mainHandler.removeCallbacksAndMessages(null)
        _binding = null
    }

    private companion object {
        const val DELAY_BEFORE_START_MS = 1500L
    }
}
