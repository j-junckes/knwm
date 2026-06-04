package dev.junckes.knwm.core

data class CompositorOptions(
    val configPath: String? = null,
)

class Compositor(
    private val options: CompositorOptions = CompositorOptions(),
) {
    fun run() {
        val server = Server.create(options)

        try {
            server.start()
            server.run()
        } finally {
            server.destroy()
        }
    }
}
