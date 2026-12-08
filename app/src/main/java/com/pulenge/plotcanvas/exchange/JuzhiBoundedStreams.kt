package com.pulenge.plotcanvas.exchange

import java.io.InputStream
import java.io.OutputStream

/** Counts bytes without buffering the complete project file in memory. */
internal class JuzhiBoundedInputStream(
    private val delegate: InputStream,
    private val maximumBytes: Long,
) : InputStream() {
    var bytesRead: Long = 0L
        private set

    init {
        require(maximumBytes >= 0L)
    }

    override fun read(): Int {
        val value = delegate.read()
        if (value < 0) return value
        if (bytesRead >= maximumBytes) throw fileTooLarge()
        bytesRead++
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (offset < 0 || length < 0 || offset > buffer.size - length) throw IndexOutOfBoundsException()
        if (length == 0) return 0
        val remaining = maximumBytes - bytesRead
        val requested = if (remaining < length.toLong()) {
            (remaining + 1L).toInt()
        } else {
            length
        }
        val count = delegate.read(buffer, offset, requested)
        if (count < 0) return count
        if (count.toLong() > remaining) throw fileTooLarge()
        bytesRead += count
        return count
    }

    override fun skip(byteCount: Long): Long {
        if (byteCount <= 0L) return 0L
        val buffer = ByteArray(minOf(DEFAULT_BUFFER_SIZE.toLong(), byteCount).toInt())
        var skipped = 0L
        while (skipped < byteCount) {
            val count = read(buffer, 0, minOf(buffer.size.toLong(), byteCount - skipped).toInt())
            if (count < 0) break
            skipped += count
        }
        return skipped
    }

    override fun available(): Int = delegate.available()

    override fun close() = delegate.close()

    override fun markSupported(): Boolean = false
}

internal class JuzhiBoundedOutputStream(
    private val delegate: OutputStream,
    private val maximumBytes: Long,
) : OutputStream() {
    var bytesWritten: Long = 0L
        private set

    init {
        require(maximumBytes >= 0L)
    }

    override fun write(value: Int) {
        ensureCapacity(1)
        delegate.write(value)
        bytesWritten++
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        if (offset < 0 || length < 0 || offset > buffer.size - length) throw IndexOutOfBoundsException()
        ensureCapacity(length)
        delegate.write(buffer, offset, length)
        bytesWritten += length
    }

    override fun flush() = delegate.flush()

    override fun close() = delegate.close()

    private fun ensureCapacity(additionalBytes: Int) {
        if (additionalBytes.toLong() > maximumBytes - bytesWritten) throw fileTooLarge()
    }
}

/** Rejects malformed, overlong, surrogate, truncated, and out-of-range UTF-8 sequences. */
internal class JuzhiStrictUtf8InputStream(
    private val delegate: InputStream,
) : InputStream() {
    private var continuationBytesRemaining = 0
    private var codePoint = 0
    private var minimumCodePoint = 0

    override fun read(): Int {
        val value = delegate.read()
        if (value < 0) {
            ensureSequenceComplete()
            return value
        }
        validate(value)
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = delegate.read(buffer, offset, length)
        if (count < 0) {
            ensureSequenceComplete()
            return count
        }
        repeat(count) { index -> validate(buffer[offset + index].toInt() and 0xff) }
        return count
    }

    override fun skip(byteCount: Long): Long {
        if (byteCount <= 0L) return 0L
        val buffer = ByteArray(minOf(DEFAULT_BUFFER_SIZE.toLong(), byteCount).toInt())
        var skipped = 0L
        while (skipped < byteCount) {
            val count = read(buffer, 0, minOf(buffer.size.toLong(), byteCount - skipped).toInt())
            if (count < 0) break
            skipped += count
        }
        return skipped
    }

    override fun available(): Int = delegate.available()

    override fun close() = delegate.close()

    override fun markSupported(): Boolean = false

    private fun validate(byte: Int) {
        if (continuationBytesRemaining == 0) {
            when (byte) {
                in 0x00..0x7f -> Unit
                in 0xc2..0xdf -> beginSequence(byte and 0x1f, continuationBytes = 1, minimum = 0x80)
                in 0xe0..0xef -> beginSequence(byte and 0x0f, continuationBytes = 2, minimum = 0x800)
                in 0xf0..0xf4 -> beginSequence(byte and 0x07, continuationBytes = 3, minimum = 0x10000)
                else -> throw invalidUtf8()
            }
            return
        }

        if (byte !in 0x80..0xbf) throw invalidUtf8()
        codePoint = (codePoint shl 6) or (byte and 0x3f)
        continuationBytesRemaining--
        if (continuationBytesRemaining == 0) {
            if (codePoint < minimumCodePoint || codePoint > 0x10ffff || codePoint in 0xd800..0xdfff) {
                throw invalidUtf8()
            }
        }
    }

    private fun beginSequence(prefix: Int, continuationBytes: Int, minimum: Int) {
        codePoint = prefix
        continuationBytesRemaining = continuationBytes
        minimumCodePoint = minimum
    }

    private fun ensureSequenceComplete() {
        if (continuationBytesRemaining != 0) throw invalidUtf8()
    }
}

internal fun InputStream.copyJuzhiBoundedTo(
    output: OutputStream,
    maximumBytes: Long = JUZHI_MAX_FILE_BYTES.toLong(),
): Long {
    val bounded = JuzhiBoundedInputStream(this, maximumBytes)
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = bounded.read(buffer)
        if (count < 0) break
        output.write(buffer, 0, count)
    }
    return bounded.bytesRead
}

private fun fileTooLarge() = JuzhiFormatException("文件超过 20 MiB 上限。")

private fun invalidUtf8() = JuzhiFormatException("文件不是有效的 UTF-8 JSON。")
