package top.sogrey.tappilot

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import top.sogrey.tappilot.data.model.LoopMode
import top.sogrey.tappilot.data.model.TapPoint
import top.sogrey.tappilot.data.model.TapScript
import top.sogrey.tappilot.databinding.FragmentFirstBinding
import top.sogrey.tappilot.permissions.Permissions
import top.sogrey.tappilot.service.TapPilotService

/**
 * 首页：权限状态区 + 手势自检 + 功能占位。
 * 脚本列表在 D2 落地（见设计文档 3.2）。
 */
class FirstFragment : Fragment() {

    private var _binding: FragmentFirstBinding? = null

    // This property is only valid between onCreateView and
    // onDestroyView.
    private val binding get() = _binding!!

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
        binding.cardAccessibility.setOnClickListener {
            Permissions.openAccessibilitySettings(requireContext())
        }
        binding.cardOverlay.setOnClickListener {
            Permissions.openOverlaySettings(requireContext())
        }
        binding.btnSelftest.setOnClickListener { startSelfTest() }
    }

    override fun onResume() {
        super.onResume()
        // 用户可能刚在系统设置里开启权限，回到前台时刷新
        refreshPermissionState()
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

        // 退到后台露出被测界面（如计算器），随后在屏幕中下位置连点 5 次
        requireActivity().moveTaskToBack(true)
        mainHandler.postDelayed({
            @Suppress("DEPRECATION")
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
            accGranted,
            if (accGranted) R.string.perm_granted else R.string.perm_denied
        )

        val overlayGranted = Permissions.canDrawOverlays(ctx)
        binding.textOverlayState.setStatus(
            overlayGranted,
            if (overlayGranted) R.string.perm_granted else R.string.perm_denied
        )
    }

    private fun TextView.setStatus(granted: Boolean, textRes: Int) {
        text = getString(textRes)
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
