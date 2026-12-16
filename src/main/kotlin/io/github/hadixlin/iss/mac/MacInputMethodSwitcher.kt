package io.github.hadixlin.iss.mac

import io.github.hadixlin.iss.InputMethodSwitcher
import io.github.hadixlin.iss.mac.MacNative.getCurrentInputSourceID
import io.github.hadixlin.iss.mac.MacNative.switchInputSource
import org.apache.commons.lang3.StringUtils.EMPTY

/**
 * @author hadix
 * @date 2018-12-23
 */
class MacInputMethodSwitcher(
	private vararg val english: String = ENGLISH_INPUT_SOURCE_CANDIDATE,
	private var nonEnglish: String?
) : InputMethodSwitcher {

	/** 由 `keep_input_source_in_insert` 配置的 insert 输入法；为 null 时由用户每次退出 insert 时的输入法决定 */
	private val configuredNonEnglish: String? = nonEnglish

	override fun storeCurrentThenSwitchToEnglish(recordCurrent: Boolean) {
		val current = getCurrentInputSourceID()
		// 始终以用户离开 insert 模式时的输入法为准（包括 ABC 等英文输入法），
		// 这样回到 insert 模式时不会再被强制切回第一次记录的中文输入法。
		if (recordCurrent && configuredNonEnglish == null) {
			nonEnglish = current
		}
		if (ENGLISH_INPUT_SOURCE == current) {
			return
		}
		switchToEnglish()
	}

	override fun switchToEnglish() {
		if (ENGLISH_INPUT_SOURCE.isNotBlank()) {
			if (switchInputSource(ENGLISH_INPUT_SOURCE) < 0) {
				// 系统英文输入法可能发生变更，导致无法切换到记录到英文输入法
				ENGLISH_INPUT_SOURCE = EMPTY
			}
		} else {
			for (englishInputSource in english) {
				if (switchInputSource(englishInputSource) < 0) {
					continue
				} else {
					ENGLISH_INPUT_SOURCE = englishInputSource
					break
				}
			}
		}
	}

	override fun restore() {
		val nonEnglish = this.nonEnglish ?: return
		switchInputSource(nonEnglish)
	}

	@Suppress("SpellCheckingInspection")
	companion object {
		private const val KEY_LAYOUT_US = "com.apple.keylayout.US"
		private const val KEY_LAYOUT_ABC = "com.apple.keylayout.ABC"
		private const val KEY_LAYOUT_UNICODEHEX = "com.apple.keylayout.UnicodeHexInput"
		private val ENGLISH_INPUT_SOURCE_CANDIDATE = arrayOf(KEY_LAYOUT_UNICODEHEX, KEY_LAYOUT_ABC, KEY_LAYOUT_US)
		private var ENGLISH_INPUT_SOURCE: String = ""
	}
}