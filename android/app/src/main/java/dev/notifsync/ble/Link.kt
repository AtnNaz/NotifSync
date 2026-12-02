package dev.notifsync.ble

/** Bir eşe giden tek BLE bağlantısı (biz peripheral ya da central olabiliriz). */
interface Link {
    /** Mesajı çerçeveleyip gönderim kuyruğuna ekler. */
    fun send(payload: ByteArray)

    /** Bağlantıyı kapatır. */
    fun close()
}
