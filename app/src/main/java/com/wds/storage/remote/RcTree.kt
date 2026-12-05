package com.wds.storage.remote

import org.json.JSONObject

/** Một ô của màn hình khung dây: hình chữ nhật theo pixel màn hình máy bị điều khiển, kèm cờ [flags] và chữ (nếu có). */
class RcNode(val l: Int, val t: Int, val r: Int, val b: Int, val flags: Int, val text: String) {
    companion object {
        const val CLICKABLE = 1
        const val EDITABLE = 2
        const val FOCUSED = 4
        const val SCROLLABLE = 8
        const val CHECKED = 16
        const val DISABLED = 32
    }
}

/**
 * Ảnh chụp cây giao diện (accessibility) của máy bị điều khiển, dùng cho chế độ khung dây: không có hình, chỉ có
 * chữ và vị trí các phần tử. Dạng truyền (JSON, gói [Rc.PKT_TREE]):
 * `{"w":..,"h":..,"pkg":"..","n":[[trái,trên,phải,dưới,cờ,"chữ"],...]}`; các ô xếp theo thứ tự vẽ (cửa sổ dưới trước, trên sau).
 */
class RcTree(val w: Int, val h: Int, val pkg: String, val nodes: List<RcNode>) {
    companion object {
        fun parse(json: String): RcTree? = try {
            val o = JSONObject(json)
            val a = o.getJSONArray("n")
            val list = ArrayList<RcNode>(a.length())
            for (i in 0 until a.length()) {
                val n = a.getJSONArray(i)
                list.add(RcNode(n.getInt(0), n.getInt(1), n.getInt(2), n.getInt(3), n.getInt(4), n.optString(5, "")))
            }
            RcTree(o.getInt("w"), o.getInt("h"), o.optString("pkg", ""), list)
        } catch (e: Exception) {
            null
        }
    }
}
