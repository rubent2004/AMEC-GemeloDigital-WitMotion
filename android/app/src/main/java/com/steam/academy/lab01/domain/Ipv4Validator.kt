package com.steam.academy.lab01.domain

data class Ipv4ValidationResult(
    val isValid: Boolean,
    val isPrivate: Boolean = true,
    val errorMessage: String? = null,
    val warningMessage: String? = null
)

object Ipv4Validator {
    fun validate(ip: String): Ipv4ValidationResult {
        if (ip.isBlank()) {
            return Ipv4ValidationResult(
                isValid = false,
                errorMessage = "Escriba una IP como 192.168.1.50"
            )
        }

        if (ip != ip.trim()) {
            return Ipv4ValidationResult(
                isValid = false,
                errorMessage = "La IP no debe contener espacios"
            )
        }

        if (ip.startsWith("ws://") || ip.startsWith("http://") || ip.startsWith("https://")) {
            return Ipv4ValidationResult(
                isValid = false,
                errorMessage = "No incluya el prefijo de protocolo (ws://)"
            )
        }

        if (ip.contains(":")) {
            return Ipv4ValidationResult(
                isValid = false,
                errorMessage = "No incluya el puerto en la IP"
            )
        }

        val parts = ip.split(".")
        if (parts.size != 4) {
            return Ipv4ValidationResult(
                isValid = false,
                errorMessage = "Escriba una IP como 192.168.1.50"
            )
        }

        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty()) {
                return Ipv4ValidationResult(
                    isValid = false,
                    errorMessage = "Escriba una IP como 192.168.1.50"
                )
            }
            if (part.length > 1 && part.startsWith("0")) {
                return Ipv4ValidationResult(
                    isValid = false,
                    errorMessage = "No use ceros a la izquierda"
                )
            }
            val num = part.toIntOrNull()
            if (num == null || num < 0 || num > 255) {
                return Ipv4ValidationResult(
                    isValid = false,
                    errorMessage = "Cada segmento debe ser entre 0 y 255"
                )
            }
            octets[i] = num
        }

        if (ip == "0.0.0.0" || ip == "255.255.255.255") {
            return Ipv4ValidationResult(
                isValid = false,
                errorMessage = "IP no permitida"
            )
        }

        val isPrivate = isPrivateIp(octets[0], octets[1])
        val warning = if (!isPrivate) "Esta IP no parece de una red local" else null

        return Ipv4ValidationResult(
            isValid = true,
            isPrivate = isPrivate,
            warningMessage = warning
        )
    }

    private fun isPrivateIp(o1: Int, o2: Int): Boolean {
        if (o1 == 10) return true
        if (o1 == 172 && o2 in 16..31) return true
        if (o1 == 192 && o2 == 168) return true
        return false
    }
}
