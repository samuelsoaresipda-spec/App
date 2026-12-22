package app.gimbaltrack

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.UUID

/**
 * BLE do gimbal: serviço FFE0, escrita em FFE1, notificações em FFE2 (como no app base).
 * Uma escrita por vez (com confirmação); se chegar comando novo enquanto espera,
 * só o mais recente é mantido. Nunca forma fila, então o gimbal não "acumula" movimento.
 */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class GimbalBle(private val ctx: Context) {
    companion object {
        val SVC: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        val CH_W: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        val CH_N: UUID = UUID.fromString("0000ffe2-0000-1000-8000-00805f9b34fb")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val mgr = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var gatt: BluetoothGatt? = null
    private var wch: BluetoothGattCharacteristic? = null
    private var inFlight = false
    private var lastWriteAt = 0L
    private var pending: ByteArray? = null
    private var lastDev: BluetoothDevice? = null
    private var userClosed = true
    private var retries = 0

    var onState: ((String) -> Unit)? = null
    @Volatile var ready = false
        private set
    var deviceName = ""
        private set

    fun scan(ms: Long, onDone: (List<BluetoothDevice>) -> Unit) {
        val adapter = mgr.adapter
        val sc = adapter?.bluetoothLeScanner
        if (adapter == null || sc == null) { onDone(emptyList()); return }
        val found = LinkedHashMap<String, BluetoothDevice>()
        adapter.bondedDevices?.forEach { found[it.address] = it }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                found[result.device.address] = result.device
            }
        }
        try { sc.startScan(cb) } catch (e: Exception) { onDone(found.values.toList()); return }
        main.postDelayed({
            try { sc.stopScan(cb) } catch (e: Exception) { }
            onDone(found.values.toList())
        }, ms)
    }

    fun connectAddress(addr: String) {
        val d = try { mgr.adapter.getRemoteDevice(addr) } catch (e: Exception) { null } ?: return
        connect(d)
    }

    private fun reconnect() {
        val d = lastDev ?: return
        try { gatt?.close() } catch (e: Exception) { }
        gatt = d.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
    }

    fun connect(dev: BluetoothDevice) {
        close()
        userClosed = false
        retries = 0
        lastDev = dev
        deviceName = try { dev.name ?: dev.address } catch (e: Exception) { dev.address }
        onState?.invoke("Conectando a $deviceName…")
        gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
    }

    fun close() {
        userClosed = true
        ready = false
        try { gatt?.disconnect(); gatt?.close() } catch (e: Exception) { }
        gatt = null
        wch = null
        synchronized(lock) { inFlight = false; pending = null }
    }

    private fun markReady() {
        if (ready || wch == null) return
        ready = true
        retries = 0
        try { ctx.getSharedPreferences("gt", Context.MODE_PRIVATE).edit().putString("dev", lastDev?.address ?: "").apply() } catch (e: Exception) { }
        onState?.invoke("Gimbal pronto: $deviceName")
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                onState?.invoke("Conectado, procurando serviços…")
                try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) } catch (e: Exception) { }
                main.postDelayed({ try { g.discoverServices() } catch (e: Exception) { } }, 400)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                ready = false
                wch = null
                onState?.invoke("Desconectado (status $status)")
                try { g.close() } catch (e: Exception) { }
                if (gatt === g) gatt = null
                if (!userClosed && retries < 6) {
                    retries++
                    onState?.invoke("Reconectando ($retries/6)…")
                    main.postDelayed({ if (!userClosed && !ready) reconnect() }, 1500)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            var ch: BluetoothGattCharacteristic? = null
            var nt: BluetoothGattCharacteristic? = null
            for (s in g.services) {
                val w = s.getCharacteristic(CH_W)
                if (w != null && (ch == null || s.uuid == SVC)) {
                    ch = w
                    nt = s.getCharacteristic(CH_N)
                }
            }
            if (ch == null) { onState?.invoke("Característica FFE1 não encontrada"); return }
            wch = ch
            val d = nt?.getDescriptor(CCCD)
            if (nt != null && d != null) {
                try {
                    g.setCharacteristicNotification(nt, true)
                    if (Build.VERSION.SDK_INT >= 33) {
                        g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        g.writeDescriptor(d)
                    }
                    main.postDelayed({ markReady() }, 1500)
                    return
                } catch (e: Exception) { }
            }
            markReady()
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            markReady()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            synchronized(lock) {
                inFlight = false
                val p = pending
                pending = null
                if (p != null) doWrite(p)
            }
        }
    }

    private fun doWrite(data: ByteArray) {
        val g = gatt ?: return
        val c = wch ?: return
        val type = if ((c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        inFlight = true
        lastWriteAt = SystemClock.elapsedRealtime()
        val ok = try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, data, type) == BluetoothStatusCodes.SUCCESS
            } else {
                c.writeType = type
                c.value = data
                g.writeCharacteristic(c)
            }
        } catch (e: Exception) { false }
        if (!ok) inFlight = false
    }

    fun send(data: ByteArray) {
        if (!ready) return
        synchronized(lock) {
            val now = SystemClock.elapsedRealtime()
            if (!inFlight || now - lastWriteAt > 150) doWrite(data) else pending = data
        }
    }
}
