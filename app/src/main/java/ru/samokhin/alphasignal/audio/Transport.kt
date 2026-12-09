package ru.samokhin.alphasignal.audio

/**
 * Состояние воспроизведения без единой строки Android API —
 * чтобы переходы (старт, стоп, mute, потеря Bluetooth) проверялись тестами.
 */
class Transport {

    enum class State { IDLE, RUNNING, MUTED, STOPPED_BY_USER, STOPPED_BT_LOST }

    @Volatile
    var state: State = State.IDLE
        private set

    /** После потери связи генерация сама не возобновляется — только вручную. */
    @Volatile
    var autoResumeAfterLink: Boolean = false

    private var listener: ((State) -> Unit)? = null

    fun onStateChanged(l: ((State) -> Unit)?) {
        listener = l
    }

    private fun set(next: State) {
        state = next
        listener?.invoke(next)
    }

    /** Возвращает true, если запуск действительно произошёл. */
    fun start(): Boolean {
        if (state == State.RUNNING) return false
        set(State.RUNNING)
        return true
    }

    fun stop(reasonWasBt: Boolean = false): Boolean {
        if (state == State.IDLE) return false
        set(if (reasonWasBt) State.STOPPED_BT_LOST else State.STOPPED_BY_USER)
        return true
    }

    fun toggleMute(): State {
        when (state) {
            State.RUNNING -> set(State.MUTED)
            State.MUTED -> set(State.RUNNING)
            else -> return state
        }
        return state
    }

    /** Bluetooth-устройство отключилось: звук немедленно прекращается. */
    fun onBluetoothLost(): State {
        if (state == State.RUNNING || state == State.MUTED) {
            set(State.STOPPED_BT_LOST)
        }
        return state
    }

    /** Связь вернулась: намеренно ничего не запускаем. */
    fun onBluetoothRestored(): State = state

    val isPlaying: Boolean
        get() = state == State.RUNNING || state == State.MUTED
}
