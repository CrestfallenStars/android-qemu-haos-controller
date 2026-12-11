package com.haos.ctl

import org.json.JSONObject

object Formats {

    /** Human-readable summary of `haosctl mdns autodetect` output. */
    fun detect(r: RootShell.Result): String {
        if (!r.ok) return "自动探测失败 rc=${r.code}\n" + r.text()
        return try {
            val o = JSONObject(r.out)
            val sb = StringBuilder("已应用 ${o.optInt("detected")} 条服务")
            val arr = o.optJSONArray("services")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val s = arr.getJSONObject(i)
                    sb.append("\n• ").append(s.optString("type")).append(' ')
                        .append(s.optInt("host_port")).append("  ")
                        .append(s.optString("instance"))
                }
            }
            val added = o.optJSONArray("added_ports")
            if (added != null && added.length() > 0) {
                sb.append("\n新增转发：")
                for (i in 0 until added.length()) {
                    val p = added.getJSONObject(i)
                    sb.append("\n  ").append(p.optString("proto")).append(' ')
                        .append(p.optInt("host")).append(" → ").append(p.optInt("guest"))
                }
            }
            sb.toString()
        } catch (e: Exception) {
            r.out.take(4000)
        }
    }
}
