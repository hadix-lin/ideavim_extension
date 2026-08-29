package io.github.hadixlin.iss

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.CommandEvent
import com.intellij.openapi.command.CommandListener
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.ex.EditorEventMulticasterEx
import com.intellij.openapi.editor.ex.FocusChangeListener
import com.intellij.util.messages.MessageBusConnection
import com.maddyhome.idea.vim.VimPlugin
import com.maddyhome.idea.vim.command.CommandState
import com.maddyhome.idea.vim.listener.VimInsertListener
import org.apache.commons.lang3.CharUtils
import org.apache.commons.lang3.StringUtils
import java.awt.KeyboardFocusManager
import java.beans.PropertyChangeListener
import java.lang.Long.MAX_VALUE
import java.util.*
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

object InputMethodAutoSwitcher {
    private val VIM_INSERT_EXIT_MODE_ACTION = arrayOf("Escape", "Esc", "VimInsertExitModeAction")

    private val EDITING_MODES = EnumSet.of(
        CommandState.Mode.INSERT,
        CommandState.Mode.REPLACE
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

    /** 全局焦点监听器 (用于触发失焦切换输入法) */
    private var globalFocusListener: PropertyChangeListener? = null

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

    private val insertListener = object : VimInsertListener {
        override fun insertModeStarted(editor: Editor) {
            if (!editor.isInsertMode) {
                return
            }
            if (contextAware) {
                val text = editor.document.charsSequence
                if (text.isEmpty()) {
                    return
                }
                val pos = editor.caretModel.primaryCaret.offset
                val closeChars = text.subSequence(
                    max(pos - 1, 0),
                    min(pos + 1, editor.document.textLength)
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
        registerGlobalFocusListener()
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
        VimPlugin.getChange().addInsertListener(insertListener)
    }

    private fun unregisterVimInsertListener() {
        VimPlugin.getChange().removeInsertListener(insertListener)
    }

    private fun registerFocusChangeListener() {
        val eventMulticaster =
            EditorFactory.getInstance().eventMulticaster as? EditorEventMulticasterEx ?: return
        eventMulticaster.addFocusChangeListener(focusListener) {}
    }

    private fun registerGlobalFocusListener() {
        // 用 JVM 全局 KeyboardFocusManager 监听 IDE 进程级失焦:
        // focusedWindow 从某个 Window 变为 null 即视为切到其他 App.
        val listener = PropertyChangeListener { evt ->
            if (evt.propertyName != "focusedWindow") return@PropertyChangeListener
            val newFocus = evt.newValue
            val oldFocus = evt.oldValue
            // oldFocus != null 且 newFocus == null 表示从某个 IDEA 窗口切走 (切到其他 App)
            if (oldFocus != null && newFocus == null) {
                if (!enabled || !VimPlugin.isEnabled()) {
                    return@PropertyChangeListener
                }
                executor?.execute { switcher.switchToInsertInputMethod() }
            }
        }
        KeyboardFocusManager.getCurrentKeyboardFocusManager()
            .addPropertyChangeListener("focusedWindow", listener)
        globalFocusListener = listener
    }

    private fun unregisterGlobalFocusListener() {
        val listener = globalFocusListener ?: return
        KeyboardFocusManager.getCurrentKeyboardFocusManager()
            .removePropertyChangeListener("focusedWindow", listener)
        globalFocusListener = null
    }

    private val focusListener = object : FocusChangeListener {

        override fun focusLost(editor: Editor) {
        }

        override fun focusGained(editor: Editor) {
            if (!enabled || !VimPlugin.isEnabled()) {
                return
            }
            val state = CommandState.getInstance(editor)
            if (state.mode !in EDITING_MODES) {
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
        unregisterGlobalFocusListener()
        executor?.shutdown()
        enabled = false
    }
}
