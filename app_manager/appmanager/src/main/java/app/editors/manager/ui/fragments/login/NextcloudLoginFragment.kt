package app.editors.manager.ui.fragments.login

import android.app.Activity
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.editors.manager.R
import app.editors.manager.databinding.FragmentNextcloudLoginBinding
import app.editors.manager.ui.activities.main.MainActivity
import app.editors.manager.ui.fragments.base.BaseAppFragment
import app.editors.manager.viewModels.login.NextcloudLogin
import app.editors.manager.viewModels.login.NextcloudLoginViewModel
import kotlinx.coroutines.launch
import lib.toolkit.base.managers.utils.putArgs

/**
 * Nextcloud's Login Flow v2: the user logs in in the browser (with the server's own login page,
 * 2FA and SSO), and the app polls the server for the app password it then signs in with
 */
class NextcloudLoginFragment : BaseAppFragment() {

    companion object {
        val TAG: String = NextcloudLoginFragment::class.java.simpleName

        private const val KEY_PORTAL = "KEY_PORTAL"

        fun newInstance(portal: String): NextcloudLoginFragment {
            return NextcloudLoginFragment().putArgs(KEY_PORTAL to portal)
        }
    }

    private val viewModel: NextcloudLoginViewModel by viewModels { NextcloudLoginViewModel.Factory }
    private var viewBinding: FragmentNextcloudLoginBinding? = null

    private val portal: String by lazy { arguments?.getString(KEY_PORTAL).orEmpty() }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        viewBinding = FragmentNextcloudLoginBinding.inflate(inflater, container, false)
        return viewBinding?.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel.start(portal)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        viewBinding = null
    }

    private fun render(state: NextcloudLogin) {
        val binding = viewBinding ?: return
        when (state) {
            NextcloudLogin.Starting -> {
                binding.progress.isVisible = true
                binding.openBrowser.isVisible = false
            }
            is NextcloudLogin.Waiting -> {
                binding.progress.isVisible = true
                binding.message.setText(R.string.nextcloud_login_waiting)
                binding.openBrowser.setText(R.string.nextcloud_login_open_browser)
                binding.openBrowser.isVisible = true
                binding.openBrowser.setOnClickListener { openBrowser(state.loginUrl) }
                if (!state.opened) {
                    openBrowser(state.loginUrl)
                    viewModel.onBrowserOpened()
                }
            }
            NextcloudLogin.Success -> with(requireActivity()) {
                setResult(Activity.RESULT_OK)
                finish()
                MainActivity.show(this)
            }
            NextcloudLogin.Timeout -> showRetry(R.string.nextcloud_login_timeout)
            is NextcloudLogin.Error -> showRetry(R.string.errors_unknown_error)
        }
    }

    private fun showRetry(message: Int) {
        val binding = viewBinding ?: return
        binding.progress.isVisible = false
        binding.message.setText(message)
        binding.openBrowser.setText(R.string.placeholder_try_again)
        binding.openBrowser.isVisible = true
        binding.openBrowser.setOnClickListener { viewModel.start(portal) }
    }

    private fun openBrowser(url: String) {
        CustomTabsIntent.Builder().build().launchUrl(requireContext(), url.toUri())
    }
}
