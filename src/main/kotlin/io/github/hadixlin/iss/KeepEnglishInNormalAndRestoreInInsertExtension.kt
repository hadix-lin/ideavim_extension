package io.github.hadixlin.iss

import com.maddyhome.idea.vim.VimPlugin
import com.maddyhome.idea.vim.api.VimOptionGroup
import com.maddyhome.idea.vim.api.setToggleOption
import com.maddyhome.idea.vim.api.unsetToggleOption
import com.maddyhome.idea.vim.ex.exExceptionMessage
import com.maddyhome.idea.vim.extension.VimExtension
import com.maddyhome.idea.vim.options.OptionAccessScope
import com.maddyhome.idea.vim.options.ToggleOption


/**
 * @author hadix
 * @date 31/03/2017
 */
class KeepEnglishInNormalAndRestoreInInsertExtension : VimExtension {

    /**
     * True when [init] turned `keep-english-in-normal` on itself, i.e. the user had not enabled it.
     * Only then [dispose] turns it back off, so an explicit `:set keep-english-in-normal` is preserved.
     */
    @Volatile
    private var enabledKeepEnglishInNormal = false

    override fun getName(): String {
        return NAME
    }

    override fun init() {
        InputMethodAutoSwitcher.restoreInInsert = true
        InputMethodAutoSwitcher.contextAware =
            VimPlugin.getVariableService().getGlobalVariableValue(CONTEXT_WARE)?.toVimNumber()?.booleanValue ?: false
        val optionGroup = VimPlugin.getOptionGroup()
        val option = optionGroup.keepEnglishInNormalOption()
        if (!optionGroup.isGloballyEnabled(option)) {
            optionGroup.setToggleOption(option, OptionAccessScope.GLOBAL(null))
            enabledKeepEnglishInNormal = true
        }
    }

    override fun dispose() {
        InputMethodAutoSwitcher.restoreInInsert = false
        if (!enabledKeepEnglishInNormal) {
            return
        }
        enabledKeepEnglishInNormal = false
        val optionGroup = VimPlugin.getOptionGroup()
        val option = optionGroup.getOption(KeepEnglishInNormalExtension.NAME) as? ToggleOption ?: return
        optionGroup.unsetToggleOption(option, OptionAccessScope.GLOBAL(null))
    }

    private fun VimOptionGroup.keepEnglishInNormalOption(): ToggleOption =
        (getOption(KeepEnglishInNormalExtension.NAME)
            ?: throw exExceptionMessage("E518", KeepEnglishInNormalExtension.NAME)) as ToggleOption

    private fun VimOptionGroup.isGloballyEnabled(option: ToggleOption): Boolean =
        getOptionValue(option, OptionAccessScope.GLOBAL(null)).booleanValue

    companion object {
        private const val CONTEXT_WARE = "context_aware"
        private const val NAME = "keep-english-in-normal-and-restore-in-insert"
    }
}
