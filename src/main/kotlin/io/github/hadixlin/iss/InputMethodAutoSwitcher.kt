package io.github.hadixlin.iss

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationActivationListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.CommandEvent
import com.intellij.openapi.command.CommandListener
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.ex.EditorEventMulticasterEx
import com.intellij.openapi.editor.ex.FocusChangeListener
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.IdeFrame
import com.intellij.util.messages.MessageBusConnection
import com.maddyhome.idea.vim.VimPlugin
import com.maddyhome.idea.vim.api.VimEditor
import com.maddyhome.idea.vim.api.injector
import com.maddyhome.idea.vim.state.mode.Mode
import org.apache.commons.lang3.CharUtils
import org.apache.commons.lang3.StringUtils
import java.lang.Long.MAX_VALUE
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

object InputMethodAutoSwitcher {
    private val VIM_INSERT_EXIT_MODE_ACTION = arrayOf("Escape", "Esc", "VimInsertExitModeAction")

    private const val RESTORE_INPUT_SOURCE_ON_DEACTIVATE = "restore_input_source_on_deactivate"

    private val EDITING_MODES: Set<Mode> = setOf(
        Mode.INSERT,
        Mode.REPLACE
    )

    @Volatile
    var restoreInInsert: Boolean = false
        set(value) {
            field = value
            if (value) {
                lastMode = injector.vimState.mode
            }
        }

    var contextAware: Boolean = false

    @Volatile
    var enabled: Boolean = false
        private set

    private var executor: ThreadPoolExecutor? = null

    @Volatile
    private var lastMode: Mode? = null

    private val switcher = SystemInputMethodSwitcher()

    private var messageBusConnection: MessageBusConnection? = null

    private var focusListenerDisposable: Disposable? = null

    private val exitInsertModeListener = object : CommandListener {
        override fun beforeCommandFinished(commandEvent: CommandEvent) {
            val leftEditingMode = handleModeChange()

            val commandName = commandEvent.commandName
            if (!StringUtils.isBlank(commandName) && commandName in VIM_INSERT_EXIT_MODE_ACTION) {
                executor?.execute {
                    switcher.storeCurrentThenSwitchToEnglish(recordCurrent = leftEditingMode)
                }
            }
        }
    }

    private val appActivationListener = object : ApplicationActivationListener {
        override fun applicationDeactivated(ideFrame: IdeFrame) {
            if (!enabled || !VimPlugin.isEnabled()) {
                return
            }
            executor?.execute {
                val restoreOnDeactivate = VimPlugin.getVariableService()
                    .getGlobalVariableValue(RESTORE_INPUT_SOURCE_ON_DEACTIVATE)
                    ?.toVimNumber()?.booleanValue ?: false
                if (restoreOnDeactivate) {
                    switcher.restore()
                }
            }
        }
    }

    /**
     * 跟踪模式切换。
     *
     * @return true 表示本次命令退出了 insert/replace 模式，此刻的输入法就是用户刚才在 insert 模式使用的输入法，
     * 应作为下次进入 insert 模式时恢复的目标。
     */
    private fun handleModeChange(): Boolean {
        val mode = injector.vimState.mode
        val previousMode = lastMode
        lastMode = mode

        if (previousMode != null && previousMode in EDITING_MODES && mode !in EDITING_MODES) {
            return true
        }

        if (!restoreInInsert || previousMode is Mode.INSERT || mode !is Mode.INSERT) {
            return false
        }
        val editor = injector.editorGroup.getSelectedEditor()
        if (contextAware && editor != null && shouldSkipRestore(editor)) {
            return false
        }
        executor?.execute { switcher.restore() }
        return false
    }

    private fun shouldSkipRestore(editor: VimEditor): Boolean {
        val text = editor.text()
        if (text.isEmpty()) {
            return true
        }
        val pos = editor.primaryCaret().offset
        val closeChars = text.subSequence(
            max(pos - 1, 0),
            min(pos + 1, text.length)
        )
        if (closeChars.any { it.isLetter() }) {
            return closeChars.any { it.isLetter() && CharUtils.isAsciiPrintable(it) }
        }
        val distantLetters = mutableListOf<Char>()
        // Check backward for previous letter
        for (i in (max(pos - 1, 0)) downTo 0) {
            val c = text[i]
            if (c.isLetter()) {
                distantLetters.add(c)
                break
            }
        }
        // Check forward for next letter
        for (i in pos until text.length) {
            val c = text[i]
            if (c.isLetter()) {
                distantLetters.add(c)
                break
            }
        }
        return distantLetters.isEmpty() || distantLetters.any { CharUtils.isAsciiPrintable(it) }
    }

    fun enable() {
        if (enabled) {
            return
        }
        enabled = true
        lastMode = injector.vimState.mode
        if (executor?.isShutdown != false) {
            executor = ThreadPoolExecutor(
                1, 1,
                MAX_VALUE, TimeUnit.DAYS,
                ArrayBlockingQueue(10),
                { r ->
                    val thread = Thread(r, "ideavim_extension")
                    thread.isDaemon = true
                    thread.priority = Thread.MAX_PRIORITY
                    thread
                },
                ThreadPoolExecutor.DiscardPolicy()
            )
        }
        registerMessageBusListeners()
        registerFocusChangeListener()
    }

    private fun registerMessageBusListeners() {
        messageBusConnection = ApplicationManager.getApplication().messageBus.connect()
        messageBusConnection?.subscribe(CommandListener.TOPIC, exitInsertModeListener)
        messageBusConnection?.subscribe(ApplicationActivationListener.TOPIC, appActivationListener)
    }

    private fun unregisterMessageBusListeners() {
        messageBusConnection?.disconnect()
    }

    private fun registerFocusChangeListener() {
        unregisterFocusChangeListener()
        val eventMulticaster =
            EditorFactory.getInstance().eventMulticaster as? EditorEventMulticasterEx ?: return
        val disposable =
            Disposer.newDisposable(ApplicationManager.getApplication(), "ideavim_extension focus listener")
        focusListenerDisposable = disposable
        eventMulticaster.addFocusChangeListener(focusListener, disposable)
    }

    private fun unregisterFocusChangeListener() {
        focusListenerDisposable?.let {
            focusListenerDisposable = null
            Disposer.dispose(it)
        }
    }

    private val focusListener = object : FocusChangeListener {

        override fun focusLost(editor: Editor) {
        }

        override fun focusGained(editor: Editor) {
            if (!enabled || !VimPlugin.isEnabled()) {
                return
            }
            val mode = injector.vimState.mode
            if (mode !in EDITING_MODES) {
                executor?.execute { switcher.switchToEnglish() }
            }
        }
    }


    fun disable() {
        if (!enabled) {
            return
        }
        unregisterMessageBusListeners()
        unregisterFocusChangeListener()
        executor?.shutdown()
        enabled = false
    }
}
