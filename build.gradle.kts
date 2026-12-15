import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

plugins {
 id("com.android.library") version "8.13.2" apply false
 id("com.google.devtools.ksp") version "2.3.10" apply false
 id("com.android.application") version "8.13.2" apply false
 id("org.jetbrains.kotlin.android") version "2.3.20" apply false
 id("org.jetbrains.kotlin.plugin.compose") version "2.3.20" apply false
}

// Different Gradle daemons can write to the same Android and native intermediates.
abstract class SonoraBuildLock : BuildService<SonoraBuildLock.Parameters>, AutoCloseable {
    interface Parameters : BuildServiceParameters {
        val lockFile: RegularFileProperty
    }

    private val channel by lazy {
        val file = parameters.lockFile.get().asFile
        file.parentFile.mkdirs()
        FileChannel.open(file.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
    }
    private val lock by lazy { channel.lock() }
    fun acquire() { check(lock.isValid) }
    override fun close() = channel.close()
}

val buildLock = gradle.sharedServices.registerIfAbsent("sonoraBuildLock", SonoraBuildLock::class) {
    parameters.lockFile.set(layout.projectDirectory.file(".gradle/sonora-workspace.lock"))
}
buildLock.get().acquire()
