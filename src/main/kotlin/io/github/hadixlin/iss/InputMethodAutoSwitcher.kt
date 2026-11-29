package io.github.hadixlin.iss

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.CommandEvent
import com.intellij.openapi.command.CommandListener
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.ex.EditorEventMulticasterEx
import com.intellij.openapi.editor.ex.FocusChangeListener
import com.intellij.openapi.util.Disposer
import com.intellij.util.messages.MessageBusConnection
import com.maddyhome.idea.vim.VimPlugin
import com.maddyhome.idea.vim.api.VimEditor
import com.maddyhome.idea.vim.api.injector
import com.maddyhome.idea.vim.common.ModeChangeListener
import com.maddyhome.idea.vim.newapi.ij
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

    private val EDITING_MODES: Set<Mode> = setOf(
        Mode.INSERT,
        Mode.REPLACE
    )

    @Volatile
    var restoreInInsert: Boolean = false
        set(value) {
            field = value
            if (value) {
                registerVimInsertListener()
            } else {
                unregisterVimInsertListener()
            }
        }

    var contextAware: Boolean = false

    @Volatile
    var enabled: Boolean = false
        private set

    private var executor: ThreadPoolExecutor? = null

    private val switcher = SystemInputMethodSwitcher()

    private var messageBusConnection: MessageBusConnection? = null

    private var focusListenerDisposable: Disposable? = null

    private val exitInsertModeListener = object : CommandListener {
        override fun beforeCommandFinished(commandEvent: CommandEvent) {
            val commandName = commandEvent.commandName
            if (StringUtils.isBlank(commandName)) {
                return
            }
            if (commandName in VIM_INSERT_EXIT_MODE_ACTION) {
                executor?.execute { switcher.storeCurrentThenSwitchToEnglish() }
                return
            }
        }
    }

    private val insertListener = object : ModeChangeListener {
        override fun modeChanged(editor: VimEditor, oldMode: Mode) {
            if (editor.mode !is Mode.INSERT) {
                return
            }
            if (!editor.ij.isInsertMode) {
                return
            }
            if (contextAware) {
                val text = editor.ij.document.charsSequence
                if (text.isEmpty()) {
                    return
                }
                val pos = editor.ij.caretModel.primaryCaret.offset
                val closeChars = text.subSequence(
                    max(pos - 1, 0),
                    min(pos + 1, editor.ij.document.textLength)
                )
                if (closeChars.any { it.isLetter() }) {
                    if (closeChars.any { it.isLetter() && CharUtils.isAsciiPrintable(it) }) {
                        return
                    }
                } else {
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
                    if (distantLetters.isEmpty() || distantLetters.any { CharUtils.isAsciiPrintable(it) }) {
                        return
                    }
                }
            }
            executor?.execute { switcher.restore() }
        }
    }

    fun enable() {
        if (enabled) {
            return
        }
        enabled = true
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
        registerExitInsertModeListener()
        registerFocusChangeListener()
        if (restoreInInsert) {
            registerVimInsertListener()
        }
    }

    private fun registerExitInsertModeListener() {
        messageBusConnection = ApplicationManager.getApplication().messageBus.connect()
        messageBusConnection?.subscribe(CommandListener.TOPIC, exitInsertModeListener)
    }

    private fun unregisterExitInsertModeListener() {
        messageBusConnection?.disconnect()
    }

    private fun registerVimInsertListener() {
        injector.listenersNotifier.modeChangeListeners.add(insertListener)
    }

    private fun unregisterVimInsertListener() {
        injector.listenersNotifier.modeChangeListeners.remove(insertListener)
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
        unregisterVimInsertListener()
        unregisterExitInsertModeListener()
        unregisterFocusChangeListener()
        executor?.shutdown()
        enabled = false
    }
}
