package br.com.neurosense.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import br.com.neurosense.live.LiveBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * Conexão BLE direta com o relógio pareado (ex.: GS11 Mini).
 * 1. Lista todos os serviços/características (diagnóstico, no logcat "NeuroWatch").
 * 2. Se o relógio tiver o serviço padrão Heart Rate (0x180D), assina 0x2A37 e publica o bpm ao vivo.
 */
@SuppressLint("MissingPermission") // a permissão BLUETOOTH_CONNECT é pedida antes de chamar connect()
object WatchBle {
    private const val TAG = "NeuroWatch"
    private val HRS: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
    private val HR_MEASUREMENT: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
    private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val VENDOR_SVC: UUID = UUID.fromString("0000ae00-0000-1000-8000-00805f9b34fb")
    private val VENDOR_NOTIFY: UUID = UUID.fromString("0000ae02-0000-1000-8000-00805f9b34fb")

    private val _status = MutableStateFlow("")
    private val _liveHr = MutableStateFlow<Int?>(null)
    private val _services = MutableStateFlow<List<String>>(emptyList())
    private val _deviceName = MutableStateFlow<String?>(null)

    private val _spo2 = MutableStateFlow<Int?>(null)
    private val _lastReadingAt = MutableStateFlow<Long?>(null)

    val status: StateFlow<String> = _status
    val liveHr: StateFlow<Int?> = _liveHr
    val spo2: StateFlow<Int?> = _spo2
    val lastReadingAt: StateFlow<Long?> = _lastReadingAt
    val services: StateFlow<List<String>> = _services
    val deviceName: StateFlow<String?> = _deviceName

    private var gatt: BluetoothGatt? = null

    /** Relógios pareados (exclui fones/caixas de som pelo nome é impossível; usa a dica [nameHint]). */
    fun findWatch(context: Context, nameHint: String = "GS11"): BluetoothDevice? {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        return adapter.bondedDevices?.firstOrNull { (it.name ?: "").contains(nameHint, ignoreCase = true) }
    }

    fun connect(context: Context) {
        if (gatt != null) return
        val device = findWatch(context)
        if (device == null) {
            _status.value = "" // sem relógio BLE antigo pareado: nada a mostrar
            return
        }
        _deviceName.value = device.name
        _status.value = "Conectando a ${device.name}…"
        gatt = device.connectGatt(context.applicationContext, true, callback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
        gatt?.close()
        gatt = null
        _status.value = "Desconectado"
        _liveHr.value = null
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            Log.i(TAG, "estado=$newState status=$status")
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                _status.value = "Conectado. Lendo serviços…"
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                _status.value = "Relógio desconectado (reconecta sozinho quando estiver perto)"
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val list = mutableListOf<String>()
            g.services.forEach { s ->
                list += "S ${s.uuid}"
                Log.i(TAG, "SERVICE ${s.uuid}")
                s.characteristics.forEach { c ->
                    list += "  C ${c.uuid} props=0x${c.properties.toString(16)}"
                    Log.i(TAG, "  CHAR ${c.uuid} props=0x${c.properties.toString(16)}")
                }
            }
            _services.value = list
            val hr = g.getService(HRS)?.getCharacteristic(HR_MEASUREMENT)
            if (hr == null) {
                // Protocolo próprio (chip JieLi): escuta em paralelo as notificações que o app do relógio recebe.
                val vendor = g.getService(VENDOR_SVC)?.getCharacteristic(VENDOR_NOTIFY)
                if (vendor != null) {
                    g.setCharacteristicNotification(vendor, true)
                    _status.value = "Conectado (protocolo próprio). Escutando o relógio…"
                    Log.i(TAG, "escutando AE02")
                } else {
                    _status.value = "Conectado, mas o relógio não envia batimento no formato padrão"
                }
                return
            }
            g.setCharacteristicNotification(hr, true)
            val d = hr.getDescriptor(CCCD) ?: return
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                g.writeDescriptor(d)
            }
            _status.value = "Recebendo batimentos ao vivo"
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            onPacket(c.uuid, value)
        }

        @Deprecated("API < 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            onPacket(c.uuid, c.value ?: return)
        }
    }

    private fun onPacket(uuid: UUID, value: ByteArray) {
        when (uuid) {
            HR_MEASUREMENT -> handleHr(value)
            VENDOR_NOTIFY -> {
                val hex = value.joinToString(" ") { "%02x".format(it) }
                Log.i(TAG, "AE02 len=${value.size} $hex")
                RawLog.add(hex)
                decodeVendor(value)
            }
        }
    }

    /**
     * Pacote de saúde do GS11 Mini: 22 bytes, bytes 0–6 zerados; bytes 7–8 variam (contador,
     * ex.: "8a 55", "80 56") e por isso não são usados como filtro.
     * Confirmado comparando com a tela do relógio em 06/11/2026:
     * byte 10 = batimento (bpm), byte 14 = oxigenação (SpO2 %).
     */
    private fun decodeVendor(v: ByteArray) {
        if (v.size != 22) return
        if ((0..6).any { v[it].toInt() != 0 }) return
        val bpm = v[10].toInt() and 0xFF
        val spo2 = v[14].toInt() and 0xFF
        if (bpm in 25..250) {
            _liveHr.value = bpm
            _lastReadingAt.value = System.currentTimeMillis()
            LiveBus.push(bpm, source = _deviceName.value ?: "Relógio")
            _status.value = "Recebendo dados do relógio"
        }
        if (spo2 in 70..100) { _spo2.value = spo2; LiveBus.pushSpo2(spo2) }
    }

    /** Formato padrão Bluetooth SIG: flags bit0 = 0 → bpm em uint8; 1 → uint16. */
    private fun handleHr(v: ByteArray) {
        if (v.size < 2) return
        val bpm = if (v[0].toInt() and 1 == 0) v[1].toInt() and 0xFF
        else (v[1].toInt() and 0xFF) or ((v.getOrNull(2)?.toInt() ?: 0) and 0xFF shl 8)
        if (bpm in 25..250) {
            _liveHr.value = bpm
            _lastReadingAt.value = System.currentTimeMillis()
            LiveBus.push(bpm, source = _deviceName.value ?: "Relógio")
        }
    }
}
