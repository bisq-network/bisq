package bisq.gradle.regtest_plugin

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

abstract class StartBitcoindTask : DefaultTask() {

    @get:InputDirectory
    abstract val dataDirectory: DirectoryProperty

    @get:Input
    abstract val port: Property<Int>

    @get:Input
    abstract val onionPort: Property<Int>

    @get:Input
    abstract val otherNodes: SetProperty<String>

    @get:Input
    abstract val rpcAllowIp: Property<String>

    @get:Input
    abstract val rpcBindPort: Property<Int>

    @get:Input
    abstract val rpcUser: Property<String>

    @get:Input
    abstract val rpcPassword: Property<String>

    @get:Input
    abstract val blockNotifyArg: Property<String>

    @get:Internal
    abstract val pidFile: RegularFileProperty

    init {
        port.convention(18444)
        onionPort.convention(18445)
        rpcAllowIp.convention("")
        rpcBindPort.convention(18443)
    }

    @TaskAction
    fun run() {
        // The seed node tasks depend on this task, so it runs again when the node was started before. A second node
        // exits on the lock of the data directory, and its PID would replace the one the stop task kills.
        if (isRpcPortInUse()) {
            logger.lifecycle("A bitcoind already listens on RPC port ${rpcBindPort.get()}, not starting another one.")
            return
        }

        val command = mutableListOf(
            "bitcoind",
            "-datadir=${dataDirectory.asFile.get().absolutePath}",
            "-regtest",

            "-port=${port.get()}",
            "-bind=127.0.0.1:${port.get()}",
            "-bind=127.0.0.1:${onionPort.get()}=onion",

            "-prune=0",
            "-txindex=1",
            "-peerbloomfilters=1",
            "-server",

            "-rpcbind=127.0.0.1:${rpcBindPort.get()}",
            "-rpcuser=${rpcUser.get()}",
            "-rpcpassword=${rpcPassword.get()}",

            "-blocknotify=${blockNotifyArg.get()}"
        )

        otherNodes.get().forEach { node -> command.add("-addnode=$node") }

        val allowIp = rpcAllowIp.get()
        if (allowIp.isNotEmpty()) {
            command.add("-rpcallowip=$allowIp")
        }

        val processBuilder = ProcessBuilder(command)
        processBuilder.redirectErrorStream(true)
        processBuilder.redirectOutput(ProcessBuilder.Redirect.DISCARD)

        val process = processBuilder.start()
        // bitcoind checks its arguments and the lock of the data directory before it serves RPC
        if (process.waitFor(STARTUP_CHECK_SECONDS, TimeUnit.SECONDS)) {
            throw GradleException(
                "bitcoind exited with code ${process.exitValue()}, see " +
                    "${dataDirectory.asFile.get().absolutePath}/regtest/debug.log"
            )
        }

        pidFile.asFile
            .get()
            .writeText(process.pid().toString())
    }

    private fun isRpcPortInUse(): Boolean =
        try {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", rpcBindPort.get()), CONNECT_TIMEOUT_MILLIS) }
            true
        } catch (e: IOException) {
            false
        }

    private companion object {
        const val STARTUP_CHECK_SECONDS = 2L
        const val CONNECT_TIMEOUT_MILLIS = 500
    }
}
