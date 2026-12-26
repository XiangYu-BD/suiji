package com.autoledger.suiji.capture

object Sanitizer {
    private val longCardRegex = Regex("""(?<!\d)(\d{4})\d{8,11}(\d{4})(?!\d)""")
    private val phoneRegex = Regex("""(?<!\d)(1[3-9]\d)\d{4}(\d{4})(?!\d)""")
    private val otpRegex = Regex("""(验证码|校验码|动态码|确认码)[：:\s]*(\d{4,8})""")

    fun sanitizeForLog(text: String, maxLen: Int = 1500): String {
        if (text.isBlank()) return ""
        var out = text.replace("\r", " ").replace(Regex("[ \\t]+"), " ").trim()
        out = longCardRegex.replace(out) { "${it.groupValues[1]}****${it.groupValues[2]}" }
        out = phoneRegex.replace(out) { "${it.groupValues[1]}****${it.groupValues[2]}" }
        out = otpRegex.replace(out) { "${it.groupValues[1]}:******" }
        return if (out.length > maxLen) out.take(maxLen) + "..." else out
    }
}
