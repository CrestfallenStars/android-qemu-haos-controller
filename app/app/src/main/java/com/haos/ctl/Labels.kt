package com.haos.ctl

import java.util.Locale

/**
 * 把 haosctl / mDNS / 端口里的技术标识翻译成用户能扫一眼看懂的名称。
 * 未命中的值一律回退到原始标识，不隐藏信息。
 */
object Labels {

    data class PortLabel(val name: String, val detail: String = "")

    fun port(host: Int): PortLabel = when (host) {
        8123 -> PortLabel(HaosApp.str(R.string.label_port_ha_web, "HA Web"), "Home Assistant")
        8124 -> PortLabel(
            HaosApp.str(R.string.label_port_ha_alt, "HA Alt Port"),
            HaosApp.str(R.string.label_port_ha_alt_sub, "Legacy / backup entry")
        )
        21064, 21065 -> PortLabel(
            HaosApp.str(R.string.label_port_homekit, "HomeKit Bridge"),
            "HomeKit Bridge"
        )
        4357 -> PortLabel("HA Observer", HaosApp.str(R.string.label_port_observer_sub, "Observer"))
        1883 -> PortLabel("MQTT", HaosApp.str(R.string.label_port_mqtt_sub, "Message broker"))
        8022 -> PortLabel("SSH", "Termux")
        4444 -> PortLabel("QEMU monitor", HaosApp.str(R.string.label_port_monitor_sub, "Internal"))
        else -> PortLabel(HaosApp.str(R.string.label_port_custom, "Custom Port"), "")
    }

    fun mdnsTypeOrNull(type: String): String? = when {
        type.startsWith("_hap._tcp") -> HaosApp.str(R.string.label_mdns_homekit, "HomeKit Bridge")
        type.startsWith("_home-assistant._tcp") -> "Home Assistant"
        type.startsWith("_services._dns-sd._udp") -> HaosApp.str(R.string.label_mdns_enum, "Service Enumeration")
        type.startsWith("_http._tcp") -> HaosApp.str(R.string.label_mdns_http, "Web Service")
        type.startsWith("_ssh._tcp") -> "SSH"
        type.startsWith("_sftp-ssh._tcp") -> "SFTP"
        type.startsWith("_mqtt._tcp") -> "MQTT"
        type.startsWith("_esphomelib._tcp") -> "ESPHome"
        else -> null
    }

    fun mdnsType(type: String): String =
        mdnsTypeOrNull(type) ?: HaosApp.str(R.string.label_mdns_other, "Other mDNS Service")

    fun http(code: Int): String = when {
        code in 200..299 -> HaosApp.str(R.string.label_http_ok, "OK")
        code in 300..399 -> HaosApp.str(R.string.label_http_redirect, "Redirect (OK)")
        code == 401 || code == 403 -> HaosApp.str(R.string.label_http_auth, "Auth required / Denied")
        code in 400..499 -> HaosApp.str(R.string.label_http_client_err, "Client error")
        code in 500..599 -> HaosApp.str(R.string.label_http_server_err, "Server error")
        code == 0 -> HaosApp.str(R.string.label_http_no_resp, "No response")
        else -> "HTTP $code"
    }

    fun txtKey(key: String): String = when (key) {
        "md" -> HaosApp.str(R.string.label_hk_md, "Model")
        "id" -> HaosApp.str(R.string.label_hk_id, "Device ID")
        "c#" -> HaosApp.str(R.string.label_hk_c, "Config #")
        "s#" -> HaosApp.str(R.string.label_hk_s, "State #")
        "ff" -> HaosApp.str(R.string.label_hk_ff, "Feature flags")
        "ci" -> HaosApp.str(R.string.label_hk_ci, "Category")
        "sf" -> HaosApp.str(R.string.label_hk_sf, "Status flags")
        "sh" -> HaosApp.str(R.string.label_hk_sh, "Setup hash")
        else -> key
    }

    fun gb(mb: Int): String = String.format(Locale.US, "%.1f", mb / 1024.0)
}
