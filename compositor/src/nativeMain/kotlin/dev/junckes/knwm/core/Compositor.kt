package dev.junckes.knwm.core

class Compositor(
    private val args: Array<String>,
) {
    fun run() {
        val server = Server.create()

        try {
            server.start()
            server.run()
        } finally {
            server.destroy()
        }
    }
}
