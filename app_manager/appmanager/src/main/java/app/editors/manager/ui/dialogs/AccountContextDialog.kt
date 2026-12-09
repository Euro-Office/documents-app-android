package app.editors.manager.ui.dialogs

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat.getColor
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import app.editors.manager.R
import app.editors.manager.databinding.AccountContextLayoutBinding
import com.nextcloud.android.common.core.utils.ecosystem.EcosystemApp
import lib.toolkit.base.managers.utils.UiUtils.setImageTint
import lib.toolkit.base.ui.dialogs.base.BaseBottomDialog

class AccountContextDialog : BaseBottomDialog() {

    interface OnAccountContextClickListener {
        fun onProfileClick()
        fun onRemoveClick()
        fun onNextcloudAppClick(app: EcosystemApp)
    }

    companion object {
        val TAG: String = AccountContextDialog::class.java.simpleName

        private const val KEY_NEXTCLOUD = "KEY_NEXTCLOUD"

        /** The other Nextcloud apps a Nextcloud account's menu opens, with their menu texts */
        val NEXTCLOUD_APPS = listOf(
            EcosystemApp.FILES to R.string.nextcloud_open_files,
            EcosystemApp.TALK to R.string.nextcloud_open_talk,
            EcosystemApp.NOTES to R.string.nextcloud_open_notes
        )

        fun newInstance(isNextcloud: Boolean = false): AccountContextDialog {
            return AccountContextDialog().apply { arguments = bundleOf(KEY_NEXTCLOUD to isNextcloud) }
        }
    }

    private var mClickListener: OnAccountContextClickListener? = null
    private var viewBinding: AccountContextLayoutBinding? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, lib.toolkit.base.R.style.Theme_Common_BottomSheetDialog)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        mClickListener = null
        viewBinding = null
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        viewBinding = AccountContextLayoutBinding.inflate(LayoutInflater.from(context), container, false)
        return viewBinding?.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initListener()
        initProfileItem()
        initNextcloudItems()
        initRemoveItem()
    }

    private fun initListener() {
        parentFragmentManager.fragments
            .find { it is OnAccountContextClickListener }
            ?.let { mClickListener = (it as OnAccountContextClickListener) }
    }


    private fun initProfileItem() {
        viewBinding?.profileItem?.let {
            it.itemImage.setImageResource(R.drawable.ic_list_item_share_user_icon)
            it.itemText.setText(R.string.fragment_profile_title)
            it.itemLayout.setOnClickListener {
                mClickListener?.onProfileClick()
                dismiss()
            }
        }
    }

    private fun initNextcloudItems() {
        if (arguments?.getBoolean(KEY_NEXTCLOUD) != true) return
        val binding = viewBinding ?: return
        listOf(binding.nextcloudFilesItem, binding.nextcloudTalkItem, binding.nextcloudNotesItem)
            .zip(NEXTCLOUD_APPS)
            .forEach { (item, app) ->
                item.root.isVisible = true
                item.itemImage.setImageResource(R.drawable.ic_storage_nextcloud)
                item.itemText.setText(app.second)
                item.itemLayout.setOnClickListener {
                    mClickListener?.onNextcloudAppClick(app.first)
                    dismiss()
                }
            }
    }

    private fun initRemoveItem() {
        viewBinding?.removeItem?.let {
            it.itemImage.setImageResource(R.drawable.ic_trash)
            setImageTint(it.itemImage, lib.toolkit.base.R.color.colorError)
            it.itemText.setText(R.string.dialog_remove_account_title)
            it.itemText.setTextColor(getColor(requireContext(), lib.toolkit.base.R.color.colorError))
            it.itemLayout.setOnClickListener {
                mClickListener?.onRemoveClick()
                dismiss()
            }
        }
    }

}