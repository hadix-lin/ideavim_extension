package io.github.hadixlin.iss

/**
 *
 * @author hadix.ly
 * @date 2018-12-23
 */
interface InputMethodSwitcher {

	/**
	 * 切换输入法到英文。
	 *
	 * @param recordCurrent 是否把当前输入法记录为下次 [restore] 的目标。只有真正退出 insert 模式时为 true；
	 * normal 模式下按 Esc 只切换英文，不覆盖已记录的 insert 输入法。
	 */
	fun storeCurrentThenSwitchToEnglish(recordCurrent: Boolean = true)

	/** 将系统恢复到上次调用 [storeCurrentThenSwitchToEnglish] 时保存的输入法 */
	fun restore()

	/** 切换输入法到英文 */
	fun switchToEnglish()
}