package ru.samokhin.alphasignal

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import ru.samokhin.alphasignal.audio.BtMonitor
import ru.samokhin.alphasignal.audio.TonePlayer
import ru.samokhin.alphasignal.audio.Transport
import ru.samokhin.alphasignal.dsp.Fft
import ru.samokhin.alphasignal.dsp.Mode
import ru.samokhin.alphasignal.dsp.Params
import ru.samokhin.alphasignal.dsp.SignalEngine
import ru.samokhin.alphasignal.dsp.SweepScale
import ru.samokhin.alphasignal.dsp.Tone
import ru.samokhin.alphasignal.dsp.Wave
import ru.samokhin.alphasignal.ui.SpectrumView
import ru.samokhin.alphasignal.ui.WaveformView
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private val params = Params()
    private val engine = SignalEngine()
    private val previewEngine = SignalEngine()
    private lateinit var player: TonePlayer
    private lateinit var bt: BtMonitor
    private val transport = Transport()

    private var sampleRateRequested = 48000
    private var sampleRate = 48000
    private var updating = false

    private val ui = Handler(Looper.getMainLooper())
    private var previewPending: Runnable? = null

    private lateinit var tvDevice: TextView
    private lateinit var tvLink: TextView
    private lateinit var tvRate: TextView
    private lateinit var tvState: TextView
    private lateinit var spMode: Spinner
    private lateinit var spWave: Spinner
    private lateinit var groupWave: View
    private lateinit var groupCommon: View
    private lateinit var groupSweep: View
    private lateinit var groupMulti: View
    private lateinit var groupBearing: View
    private lateinit var etFreq: EditText
    private lateinit var etPeriod: EditText
    private lateinit var spPeriodUnit: Spinner
    private lateinit var sbAmp: SeekBar
    private lateinit var tvAmp: TextView
    private lateinit var etPhase: EditText
    private lateinit var etDuration: EditText
    private lateinit var cbLoop: CheckBox
    private lateinit var etSweepStart: EditText
    private lateinit var etSweepEnd: EditText
    private lateinit var etSweepSec: EditText
    private lateinit var spSweepScale: Spinner
    private lateinit var cbSweepLoop: CheckBox
    private lateinit var llTones: LinearLayout
    private lateinit var etRpm: EditText
    private lateinit var tvRpmHz: TextView
    private lateinit var etDefect: EditText
    private lateinit var etRes: EditText
    private lateinit var etDecay: EditText
    private lateinit var etHit: EditText
    private lateinit var etNoise: EditText
    private lateinit var etSeed: EditText
    private lateinit var cbJitter: CheckBox
    private lateinit var tvHighFreq: TextView
    private lateinit var tvClip: TextView
    private lateinit var wvWave: WaveformView
    private lateinit var svSpectrum: SpectrumView
    private lateinit var btnMute: Button

    private val toneViews = ArrayList<Triple<EditText, EditText, EditText>>()

    private val ticker = object : Runnable {
        override fun run() {
            refreshRuntimeInfo()
            if (transport.isPlaying || player.isRunning) ui.postDelayed(this, 400)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bindViews()
        buildToneRows()

        engine.sampleRate = sampleRate
        engine.params = params
        previewEngine.params = params.copy()

        player = TonePlayer(engine)
        player.onError = { msg -> ui.post { toast(msg) } }
        player.onFinished = {
            ui.post {
                if (transport.isPlaying) transport.stop()
                refreshRuntimeInfo()
            }
        }

        bt = BtMonitor(this)
        bt.onChanged = { name, up -> ui.post { renderLink(name, up) } }
        bt.onLost = {
            ui.post {
                if (transport.isPlaying || player.isRunning) {
                    player.stop()
                    transport.onBluetoothLost()
                    toast("Bluetooth отключён — генерация остановлена")
                    refreshRuntimeInfo()
                }
            }
        }
        bt.start()

        setupListeners()
        askBluetoothPermission()
        loadPreset(auto = true)
        applyToUi()
        schedulePreview()
    }

    override fun onResume() {
        super.onResume()
        bt.refresh()
        refreshRuntimeInfo()
    }

    override fun onDestroy() {
        player.stop()
        bt.stop()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // --------------------------------------------------------------- привязка

    private fun bindViews() {
        tvDevice = findViewById(R.id.tvDevice)
        tvLink = findViewById(R.id.tvLink)
        tvRate = findViewById(R.id.tvRate)
        tvState = findViewById(R.id.tvState)
        spMode = findViewById(R.id.spMode)
        spWave = findViewById(R.id.spWave)
        groupWave = findViewById(R.id.groupWave)
        groupCommon = findViewById(R.id.groupCommon)
        groupSweep = findViewById(R.id.groupSweep)
        groupMulti = findViewById(R.id.groupMulti)
        groupBearing = findViewById(R.id.groupBearing)
        etFreq = findViewById(R.id.etFreq)
        etPeriod = findViewById(R.id.etPeriod)
        spPeriodUnit = findViewById(R.id.spPeriodUnit)
        sbAmp = findViewById(R.id.sbAmp)
        tvAmp = findViewById(R.id.tvAmp)
        etPhase = findViewById(R.id.etPhase)
        etDuration = findViewById(R.id.etDuration)
        cbLoop = findViewById(R.id.cbLoop)
        etSweepStart = findViewById(R.id.etSweepStart)
        etSweepEnd = findViewById(R.id.etSweepEnd)
        etSweepSec = findViewById(R.id.etSweepSec)
        spSweepScale = findViewById(R.id.spSweepScale)
        cbSweepLoop = findViewById(R.id.cbSweepLoop)
        llTones = findViewById(R.id.llTones)
        etRpm = findViewById(R.id.etRpm)
        tvRpmHz = findViewById(R.id.tvRpmHz)
        etDefect = findViewById(R.id.etDefect)
        etRes = findViewById(R.id.etRes)
        etDecay = findViewById(R.id.etDecay)
        etHit = findViewById(R.id.etHit)
        etNoise = findViewById(R.id.etNoise)
        etSeed = findViewById(R.id.etSeed)
        cbJitter = findViewById(R.id.cbJitter)
        tvHighFreq = findViewById(R.id.tvHighFreq)
        tvClip = findViewById(R.id.tvClip)
        wvWave = findViewById(R.id.wvWave)
        svSpectrum = findViewById(R.id.svSpectrum)
        btnMute = findViewById(R.id.btnMute)

        tvRate.setOnClickListener { toggleSampleRate() }
    }

    private fun buildToneRows() {
        for (i in 0 until 6) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val label = TextView(this).apply {
                text = (i + 1).toString()
                setTextColor(0xFF8B98A5.toInt())
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(44))
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val etF = makeNumberField("1000", decimal = true)
            val etA = makeNumberField("0", decimal = true)
            val etP = makeNumberField("0", decimal = true)
            row.addView(label)
            row.addView(etF)
            row.addView(etA)
            row.addView(etP)
            llTones.addView(row)
            toneViews.add(Triple(etF, etA, etP))

            val apply = {
                val tone = params.tones[i]
                tone.freq = parse(etF, tone.freq)
                tone.ampPct = parse(etA, tone.ampPct)
                tone.phaseDeg = parse(etP, tone.phaseDeg)
                schedulePreview()
            }
            etF.addTextChangedListener(watch { if (!updating) apply() })
            etA.addTextChangedListener(watch { if (!updating) apply() })
            etP.addTextChangedListener(watch { if (!updating) apply() })
        }
    }

    private fun makeNumberField(hint: String, decimal: Boolean): EditText {
        return EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            }
            setBackgroundResource(R.drawable.field_bg)
            setTextColor(0xFFE6EDF3.toInt())
            setHintTextColor(0xFF8B98A5.toInt())
            textSize = 14f
            inputType = if (decimal) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            else InputType.TYPE_CLASS_NUMBER
            this.hint = hint
        }
    }

    // --------------------------------------------------------------- слушатели

    private fun setupListeners() {
        spMode.setOnItemSelectedListener = simpleListener { pos ->
            params.mode = Mode.values()[pos.coerceIn(0, Mode.values().size - 1)]
            applyVisibility()
            schedulePreview()
        }
        spWave.setOnItemSelectedListener = simpleListener { pos ->
            params.wave = Wave.values()[pos.coerceIn(0, Wave.values().size - 1)]
            schedulePreview()
        }
        spSweepScale.setOnItemSelectedListener = simpleListener { pos ->
            params.sweepScale = if (pos == 1) SweepScale.LOG else SweepScale.LINEAR
            schedulePreview()
        }

        etFreq.addTextChangedListener(watch {
            if (updating) return@watch
            val f = parse(etFreq, params.freq)
            params.freq = f.coerceIn(10.0, maxFreq())
            syncPeriodField()
            schedulePreview()
        })
        etPeriod.addTextChangedListener(watch {
            if (updating) return@watch
            val unitMs = spPeriodUnit.selectedItemPosition == 1
            val raw = parse(etPeriod, 0.0)
            val us = if (unitMs) raw * 1000.0 else raw
            if (us > 0.0) {
                params.freq = Params.freqFromPeriodMicros(us).coerceIn(10.0, maxFreq())
                updating = true
                etFreq.setText(formatNum(params.freq))
                updating = false
                schedulePreview()
            }
        })
        spPeriodUnit.setOnItemSelectedListener = simpleListener {
            syncPeriodField()
        }

        sbAmp.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                params.ampPct = progress.toDouble()
                tvAmp.text = "$progress %"
                schedulePreview()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        etPhase.addTextChangedListener(watch {
            if (updating) return@watch
            params.phaseDeg = parse(etPhase, params.phaseDeg)
            schedulePreview()
        })
        etDuration.addTextChangedListener(watch {
            if (updating) return@watch
            params.durationSec = parse(etDuration, params.durationSec).coerceAtLeast(0.0)
        })
        cbLoop.setOnCheckedChangeListener { _, checked -> params.loop = checked }

        etSweepStart.addTextChangedListener(watch {
            if (updating) return@watch
            params.sweepStart = parse(etSweepStart, params.sweepStart).coerceIn(10.0, maxFreq())
            schedulePreview()
        })
        etSweepEnd.addTextChangedListener(watch {
            if (updating) return@watch
            params.sweepEnd = parse(etSweepEnd, params.sweepEnd).coerceIn(10.0, maxFreq())
            schedulePreview()
        })
        etSweepSec.addTextChangedListener(watch {
            if (updating) return@watch
            params.sweepSec = parse(etSweepSec, params.sweepSec).coerceIn(0.5, 600.0)
            schedulePreview()
        })
        cbSweepLoop.setOnCheckedChangeListener { _, checked -> params.sweepLoop = checked }

        etRpm.addTextChangedListener(watch {
            if (updating) return@watch
            params.rpm = parse(etRpm, params.rpm).coerceIn(60.0, 6000.0)
            tvRpmHz.text = String.format("%.1f Гц", params.rpm / 60.0)
            schedulePreview()
        })
        etDefect.addTextChangedListener(watch {
            if (updating) return@watch
            params.defectHz = parse(etDefect, params.defectHz).coerceIn(20.0, 500.0)
            schedulePreview()
        })
        etRes.addTextChangedListener(watch {
            if (updating) return@watch
            params.resonanceHz = parse(etRes, params.resonanceHz).coerceIn(1000.0, 10000.0)
            schedulePreview()
        })
        etDecay.addTextChangedListener(watch {
            if (updating) return@watch
            params.decayMs = parse(etDecay, params.decayMs).coerceIn(0.5, 100.0)
            schedulePreview()
        })
        etHit.addTextChangedListener(watch {
            if (updating) return@watch
            params.hitAmpPct = parse(etHit, params.hitAmpPct).coerceIn(0.0, 100.0)
            schedulePreview()
        })
        etNoise.addTextChangedListener(watch {
            if (updating) return@watch
            params.noisePct = parse(etNoise, params.noisePct).coerceIn(0.0, 30.0)
            schedulePreview()
        })
        etSeed.addTextChangedListener(watch {
            if (updating) return@watch
            params.seed = parse(etSeed, params.seed.toDouble()).toLong()
            schedulePreview()
        })
        cbJitter.setOnCheckedChangeListener { _, checked ->
            params.jitter = checked
            schedulePreview()
        }

        findViewById<Button>(R.id.btnStart).setOnClickListener { startPlayback() }
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            player.stop()
            transport.stop()
            refreshRuntimeInfo()
        }
        btnMute.setOnClickListener {
            val st = transport.toggleMute()
            player.setMuted(st == Transport.State.MUTED)
            btnMute.text = if (st == Transport.State.MUTED) "UNMUTE" else "MUTE"
            refreshRuntimeInfo()
        }
        findViewById<Button>(R.id.btnSave).setOnClickListener {
            savePreset()
            toast("Пресет сохранён на телефоне")
        }
        findViewById<Button>(R.id.btnLoad).setOnClickListener {
            loadPreset(auto = false)
            applyToUi()
            schedulePreview()
            toast("Пресет загружен")
        }

        findViewById<Button>(R.id.btnPresetA).setOnClickListener {
            params.sweepStart = 20.0; params.sweepEnd = 1000.0; params.sweepSec = 10.0
            applyToUi(); schedulePreview()
        }
        findViewById<Button>(R.id.btnPresetB).setOnClickListener {
            params.sweepStart = 100.0; params.sweepEnd = 10000.0; params.sweepSec = 20.0
            applyToUi(); schedulePreview()
        }
        findViewById<Button>(R.id.btnPresetC).setOnClickListener {
            params.sweepStart = 1000.0; params.sweepEnd = 20000.0; params.sweepSec = 30.0
            applyToUi(); schedulePreview()
        }
        findViewById<Button>(R.id.btnDefect50).setOnClickListener { setDefect(50.0) }
        findViewById<Button>(R.id.btnDefect100).setOnClickListener { setDefect(100.0) }
        findViewById<Button>(R.id.btnDefect150).setOnClickListener { setDefect(150.0) }
        findViewById<Button>(R.id.btnDefect200).setOnClickListener { setDefect(200.0) }
    }

    private fun setDefect(hz: Double) {
        params.defectHz = hz
        updating = true
        etDefect.setText(formatNum(hz))
        updating = false
        schedulePreview()
    }

    private fun simpleListener(onPick: (Int) -> Unit): android.widget.AdapterView.OnItemSelectedListener {
        return object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                onPick(position)
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
    }

    private fun watch(block: () -> Unit): TextWatcher {
        return object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                block()
            }
        }
    }

    // ---------------------------------------------------------------- запуск

    private fun startPlayback() {
        collectParams()
        val maxF = maxFreq()
        when (params.mode) {
            Mode.SINUSOID, Mode.MULTITONE -> if (params.freq > maxF) {
                toast("Частота выше ${maxF.roundToInt()} Гц — уменьшите")
                return
            }
            Mode.SWEEP -> if (params.sweepStart > maxF || params.sweepEnd > maxF) {
                toast("Свип выходит за ${maxF.roundToInt()} Гц — уменьшите")
                return
            }
            Mode.BEARING -> if (params.resonanceHz >= sampleRate / 2.0) {
                toast("Резонанс выше Найквиста — уменьшите")
                return
            }
        }
        val ok = player.start(
            sampleRateRequested,
            if (params.loop) 0.0 else params.durationSec,
            params.loop,
            false
        )
        if (!ok) return
        sampleRate = player.sampleRate
        if (player.fellBackTo48k) toast("96 000 Гц не поддержано — включено 48 000 Гц")
        transport.start()
        btnMute.text = "MUTE"
        tvRate.text = "Fs: ${formatSampleRate(sampleRate)} Гц"
        schedulePreview()
        ui.removeCallbacks(ticker)
        ui.post(ticker)
        refreshRuntimeInfo()
    }

    private fun toggleSampleRate() {
        if (transport.isPlaying) {
            toast("Сначала STOP")
            return
        }
        sampleRateRequested = if (sampleRateRequested == 48000) 96000 else 48000
        sampleRate = sampleRateRequested
        tvRate.text = "Fs: ${formatSampleRate(sampleRateRequested)} Гц (запрошено)"
        schedulePreview()
    }

    private fun collectParams() {
        params.freq = parse(etFreq, params.freq).coerceIn(10.0, maxFreq())
        params.phaseDeg = parse(etPhase, params.phaseDeg)
        params.durationSec = parse(etDuration, params.durationSec).coerceAtLeast(0.0)
        params.ampPct = sbAmp.progress.toDouble()
        params.loop = cbLoop.isChecked
        params.sweepStart = parse(etSweepStart, params.sweepStart).coerceIn(10.0, maxFreq())
        params.sweepEnd = parse(etSweepEnd, params.sweepEnd).coerceIn(10.0, maxFreq())
        params.sweepSec = parse(etSweepSec, params.sweepSec).coerceIn(0.5, 600.0)
        params.sweepLoop = cbSweepLoop.isChecked
        params.rpm = parse(etRpm, params.rpm).coerceIn(60.0, 6000.0)
        params.defectHz = parse(etDefect, params.defectHz).coerceIn(20.0, 500.0)
        params.resonanceHz = parse(etRes, params.resonanceHz).coerceIn(1000.0, 10000.0)
        params.decayMs = parse(etDecay, params.decayMs).coerceIn(0.5, 100.0)
        params.hitAmpPct = parse(etHit, params.hitAmpPct).coerceIn(0.0, 100.0)
        params.noisePct = parse(etNoise, params.noisePct).coerceIn(0.0, 30.0)
        params.seed = parse(etSeed, params.seed.toDouble()).toLong()
        params.jitter = cbJitter.isChecked
        for (i in 0 until 6) {
            val (f, a, p) = toneViews[i]
            params.tones[i].freq = parse(f, params.tones[i].freq).coerceIn(10.0, maxFreq())
            params.tones[i].ampPct = parse(a, params.tones[i].ampPct).coerceIn(0.0, 100.0)
            params.tones[i].phaseDeg = parse(p, params.tones[i].phaseDeg)
        }
    }

    // ------------------------------------------------------------------ UI

    private fun applyToUi() {
        updating = true
        spMode.setSelection(params.mode.ordinal)
        spWave.setSelection(params.wave.ordinal)
        spSweepScale.setSelection(if (params.sweepScale == SweepScale.LOG) 1 else 0)
        etFreq.setText(formatNum(params.freq))
        syncPeriodField()
        etPhase.setText(formatNum(params.phaseDeg))
        etDuration.setText(formatNum(params.durationSec))
        cbLoop.isChecked = params.loop
        sbAmp.progress = params.ampPct.roundToInt().coerceIn(0, 100)
        tvAmp.text = "${sbAmp.progress} %"
        etSweepStart.setText(formatNum(params.sweepStart))
        etSweepEnd.setText(formatNum(params.sweepEnd))
        etSweepSec.setText(formatNum(params.sweepSec))
        cbSweepLoop.isChecked = params.sweepLoop
        etRpm.setText(formatNum(params.rpm))
        tvRpmHz.text = String.format("%.1f Гц", params.rpm / 60.0)
        etDefect.setText(formatNum(params.defectHz))
        etRes.setText(formatNum(params.resonanceHz))
        etDecay.setText(formatNum(params.decayMs))
        etHit.setText(formatNum(params.hitAmpPct))
        etNoise.setText(formatNum(params.noisePct))
        etSeed.setText(params.seed.toString())
        cbJitter.isChecked = params.jitter
        for (i in 0 until 6) {
            val tone = params.tones[i]
            val (f, a, p) = toneViews[i]
            f.setText(formatNum(tone.freq))
            a.setText(formatNum(tone.ampPct))
            p.setText(formatNum(tone.phaseDeg))
        }
        updating = false
        applyVisibility()
        refreshRuntimeInfo()
    }

    private fun applyVisibility() {
        groupWave.visibility = if (params.mode == Mode.SINUSOID) View.VISIBLE else View.GONE
        groupSweep.visibility = if (params.mode == Mode.SWEEP) View.VISIBLE else View.GONE
        groupMulti.visibility = if (params.mode == Mode.MULTITONE) View.VISIBLE else View.GONE
        groupBearing.visibility = if (params.mode == Mode.BEARING) View.VISIBLE else View.GONE
        updateHighFrequencyWarning()
    }

    private fun updateHighFrequencyWarning() {
        val high = when (params.mode) {
            Mode.SINUSOID -> Params.isHighFrequency(params.freq)
            Mode.SWEEP -> Params.isHighFrequency(params.sweepEnd)
            Mode.MULTITONE -> params.tones.any { it.ampPct > 0 && Params.isHighFrequency(it.freq) }
            Mode.BEARING -> false
        }
        tvHighFreq.visibility = if (high) View.VISIBLE else View.GONE
    }

    private fun refreshRuntimeInfo() {
        renderLink(bt.deviceName, bt.linkUp)
        tvRate.text = "Fs: ${formatSampleRate(sampleRate)} Гц" + when {
            player.isRunning && player.fellBackTo48k -> " · 96k не поддержано"
            transport.isPlaying -> " · поток идёт"
            else -> ""
        }
        tvState.text = when (transport.state) {
            Transport.State.RUNNING -> "PLAY"
            Transport.State.MUTED -> "MUTE"
            Transport.State.STOPPED_BT_LOST -> "BT LOST"
            Transport.State.STOPPED_BY_USER -> "STOP"
            Transport.State.IDLE -> "STOP"
        }
        tvState.setTextColor(
            when (transport.state) {
                Transport.State.RUNNING -> 0xFF3DD6A8.toInt()
                Transport.State.MUTED -> 0xFFFFC857.toInt()
                Transport.State.STOPPED_BT_LOST -> 0xFFFF6B6B.toInt()
                else -> 0xFF8B98A5.toInt()
            }
        )
        updateClipIndicator()
        updateHighFrequencyWarning()
    }

    private fun renderLink(name: String?, up: Boolean) {
        if (up && name != null) {
            tvDevice.text = "Выход: $name"
            tvLink.text = "Bluetooth: подключён"
            tvLink.setTextColor(0xFF3DD6A8.toInt())
        } else {
            tvDevice.text = "Выход: ${bt.outputType}"
            tvLink.text = "Bluetooth: не подключён — звук идёт на обычный выход"
            tvLink.setTextColor(0xFF8B98A5.toInt())
        }
    }

    private fun updateClipIndicator() {
        val clipped = engine.clippedSamples
        if (clipped > 0) {
            tvClip.text = "Цифровой клиппинг: да ($clipped сэмплов) — уменьшите амплитуду"
            tvClip.setTextColor(0xFFFF6B6B.toInt())
        } else {
            tvClip.text = "Цифровой клиппинг: нет"
            tvClip.setTextColor(0xFF3DD6A8.toInt())
        }
    }

    private fun schedulePreview() {
        updateHighFrequencyWarning()
        previewPending?.let { ui.removeCallbacks(it) }
        val r = Runnable { updatePreview() }
        previewPending = r
        ui.postDelayed(r, 180)
    }

    private fun updatePreview() {
        if (isFinishing || isDestroyed) return
        previewEngine.sampleRate = sampleRate
        previewEngine.params = params.copy()
        previewEngine.reset()
        val size = 8192
        val buf = ShortArray(size)
        previewEngine.render(buf, 0, size, 1.0)

        val floats = FloatArray(size) { buf[it] / 32768f }
        val shownFreq = when (params.mode) {
            Mode.SINUSOID -> if (params.wave == Wave.NOISE) 0.0 else params.freq
            else -> 0.0
        }
        wvWave.setSignal(floats, sampleRate, shownFreq)

        val doubles = DoubleArray(size) { buf[it].toDouble() }
        svSpectrum.setSpectrum(Fft.magnitudes(doubles, size), sampleRate, size)
    }

    // -------------------------------------------------------------- пресеты

    private fun savePreset() {
        collectParams()
        val o = JSONObject()
        o.put("mode", params.mode.name)
        o.put("wave", params.wave.name)
        o.put("freq", params.freq)
        o.put("amp", params.ampPct)
        o.put("phase", params.phaseDeg)
        o.put("duration", params.durationSec)
        o.put("loop", params.loop)
        o.put("sweepStart", params.sweepStart)
        o.put("sweepEnd", params.sweepEnd)
        o.put("sweepSec", params.sweepSec)
        o.put("sweepScale", params.sweepScale.name)
        o.put("sweepLoop", params.sweepLoop)
        o.put("rpm", params.rpm)
        o.put("defectHz", params.defectHz)
        o.put("resonanceHz", params.resonanceHz)
        o.put("decayMs", params.decayMs)
        o.put("hitAmp", params.hitAmpPct)
        o.put("jitter", params.jitter)
        o.put("noise", params.noisePct)
        o.put("seed", params.seed)
        val arr = JSONArray()
        for (t in params.tones) {
            val tObj = JSONObject()
            tObj.put("f", t.freq)
            tObj.put("a", t.ampPct)
            tObj.put("p", t.phaseDeg)
            arr.put(tObj)
        }
        o.put("tones", arr)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY, o.toString()).commit()
    }

    private fun loadPreset(auto: Boolean) {
        val raw = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY, null) ?: return
        try {
            val o = JSONObject(raw)
            params.mode = runCatching { Mode.valueOf(o.optString("mode", "SINUSOID")) }.getOrDefault(Mode.SINUSOID)
            params.wave = runCatching { Wave.valueOf(o.optString("wave", "SINE")) }.getOrDefault(Wave.SINE)
            params.freq = o.optDouble("freq", params.freq)
            params.ampPct = o.optDouble("amp", params.ampPct)
            params.phaseDeg = o.optDouble("phase", params.phaseDeg)
            params.durationSec = o.optDouble("duration", params.durationSec)
            params.loop = o.optBoolean("loop", params.loop)
            params.sweepStart = o.optDouble("sweepStart", params.sweepStart)
            params.sweepEnd = o.optDouble("sweepEnd", params.sweepEnd)
            params.sweepSec = o.optDouble("sweepSec", params.sweepSec)
            params.sweepScale = runCatching { SweepScale.valueOf(o.optString("sweepScale", "LINEAR")) }
                .getOrDefault(SweepScale.LINEAR)
            params.sweepLoop = o.optBoolean("sweepLoop", params.sweepLoop)
            params.rpm = o.optDouble("rpm", params.rpm)
            params.defectHz = o.optDouble("defectHz", params.defectHz)
            params.resonanceHz = o.optDouble("resonanceHz", params.resonanceHz)
            params.decayMs = o.optDouble("decayMs", params.decayMs)
            params.hitAmpPct = o.optDouble("hitAmp", params.hitAmpPct)
            params.jitter = o.optBoolean("jitter", params.jitter)
            params.noisePct = o.optDouble("noise", params.noisePct)
            params.seed = o.optLong("seed", params.seed)
            val arr = o.optJSONArray("tones")
            if (arr != null) {
                for (i in 0 until min(6, arr.length())) {
                    val t = arr.getJSONObject(i)
                    params.tones[i].freq = t.optDouble("f", params.tones[i].freq)
                    params.tones[i].ampPct = t.optDouble("a", params.tones[i].ampPct)
                    params.tones[i].phaseDeg = t.optDouble("p", params.tones[i].phaseDeg)
                }
            }
        } catch (_: Exception) {
            if (!auto) toast("Пресет повреждён — оставлены текущие настройки")
        }
    }

    // ------------------------------------------------------------- служебное

    private fun syncPeriodField() {
        val unitMs = spPeriodUnit.selectedItemPosition == 1
        val us = Params.periodMicros(params.freq)
        val value = if (unitMs) us / 1000.0 else us
        val wasUpdating = updating
        updating = true
        etPeriod.setText(formatNum(value))
        updating = wasUpdating
    }

    private fun maxFreq(): Double = min(20000.0, Params.maxFreq(sampleRateRequested))

    private fun parse(et: EditText, def: Double): Double {
        val text = et.text.toString().trim().replace(',', '.')
        return text.toDoubleOrNull() ?: def
    }

    private fun formatNum(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return "0"
        return if (v == v.toLong().toDouble()) v.toLong().toString()
        else String.format("%.4f", v).trimEnd('0').trimEnd('.')
    }

    private fun formatSampleRate(fs: Int): String =
        if (fs >= 1000) "${fs / 1000} ${String.format("%03d", fs % 1000)}" else fs.toString()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun askBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 7)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7) bt.refresh()
    }

    companion object {
        private const val PREFS = "alpha_signal"
        private const val KEY = "preset_last"
    }
}
