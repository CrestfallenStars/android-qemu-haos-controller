package com.haos.ctl

import java.util.Locale

/**
 * 把 haosctl / mDNS / 端口里的技术标识翻译成用户能扫一眼看懂的名称。
 * 未命中的值一律回退到原始标识，不隐藏信息。
 */
object Labels {

    data class PortLabel(val name: String, val detail: String = "")

    fun port(host: Int): PortLabel = when (host) {
        8123 -> PortLabel("HA 网页", "Home Assistant")
        8124 -> PortLabel("HA 备用端口", "旧版/备用入口")
        21064, 21065 -> PortLabel("HomeKit 桥", "HomeKit Bridge")
        4357 -> PortLabel("HA Observer", "观察器")
        1883 -> PortLabel("MQTT", "消息服务")
        8022 -> PortLabel("SSH", "Termux")
        4444 -> PortLabel("QEMU monitor", "内部")
        else -> PortLabel("自定义端口", "")
    }

    fun mdnsType(type: String): String = when {
        type.startsWith("_hap._tcp") -> "HomeKit 桥"
        type.startsWith("_home-assistant._tcp") -> "Home Assistant"
        type.startsWith("_services._dns-sd._udp") -> "服务枚举"
        type.startsWith("_http._tcp") -> "网页服务"
        type.startsWith("_ssh._tcp") -> "SSH"
        type.startsWith("_sftp-ssh._tcp") -> "SFTP"
        type.startsWith("_mqtt._tcp") -> "MQTT"
        type.startsWith("_esphomelib._tcp") -> "ESPHome"
        else -> "其他 mDNS 服务"
    }

    fun http(code: Int): String = when {
        code in 200..299 -> "正常"
        code in 300..399 -> "跳转（正常）"
        code == 401 || code == 403 -> "需要登录/被拒绝"
        code in 400..499 -> "页面错误"
        code in 500..599 -> "服务端错误"
        code == 0 -> "无响应"
        else -> "HTTP $code"
    }

    fun txtKey(key: String): String = when (key) {
        "md" -> "型号"
        "id" -> "设备 ID"
        "c#" -> "配置版本"
        "s#" -> "状态版本"
        "ff" -> "特性标志"
        "ci" -> "类别"
        "sf" -> "状态标志"
        "sh" -> "设置哈希"
        else -> key
    }

    fun gb(mb: Int): String = String.format(Locale.US, "%.1f", mb / 1024.0)
}
