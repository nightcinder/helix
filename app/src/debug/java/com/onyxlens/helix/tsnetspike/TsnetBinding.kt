package com.onyxlens.helix.tsnetspike

import com.onyxlens.helix.stream.nv.NvHttp
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

internal const val LOOPBACK = "127.0.0.1"
internal const val DEFAULT_RTSP_PORT = 48010

/** The CI debug variant can compile and display setup instructions without the local gomobile AAR. */
internal class TsnetBinding private constructor() {
    private val api = Class.forName("helixtsnet.Helixtsnet")
    private val start = api.getMethod("start", String::class.java, String::class.java)
    private val state = api.getMethod("state")
    private val loginUrl = api.getMethod("loginURL")
    private val forward = api.getMethod(
        "forward",
        String::class.java,
        Long::class.javaPrimitiveType,
        String::class.java,
        Long::class.javaPrimitiveType,
    )
    private val stopForwards = api.getMethod("stopForwards")
    private val stop = api.getMethod("stop")

    fun start(dir: String, hostname: String) {
        start.call(dir, hostname)
    }

    fun state(): String = state.call() as String

    fun loginUrl(): String = loginUrl.call() as String

    fun forward(protocol: String, port: Int, host: String) {
        forward.call(protocol, port.toLong(), host, port.toLong())
    }

    fun stopForwards() {
        stopForwards.call()
    }

    fun stop() {
        stop.call()
    }

    private fun Method.call(vararg args: Any): Any? = try {
        invoke(null, *args)
    } catch (error: InvocationTargetException) {
        throw IOException(error.targetException.message, error)
    }

    companion object {
        fun load(): TsnetBinding = try {
            TsnetBinding()
        } catch (error: ReflectiveOperationException) {
            throw IOException("The tsnet AAR is missing or incompatible.", error)
        } catch (error: LinkageError) {
            throw IOException("This device could not load the tsnet library.", error)
        }
    }
}

internal class SpikeForwards(private val binding: TsnetBinding, private val host: String) {
    private val bound = mutableSetOf<Pair<String, Int>>()

    @Synchronized
    fun bind(protocol: String, port: Int) {
        val key = protocol to port
        if (key !in bound) {
            binding.forward(protocol, port, host)
            bound.add(key)
        }
    }

    @Synchronized
    fun reset() {
        binding.stopForwards()
        bound.clear()
    }

    fun bindPairingPorts() {
        bind("tcp", NvHttp.DEFAULT_HTTP_PORT)
        bind("tcp", NvHttp.DEFAULT_HTTPS_PORT)
    }
}
