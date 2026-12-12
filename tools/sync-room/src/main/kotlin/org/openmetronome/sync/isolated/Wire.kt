package org.openmetronome.sync.isolated

import org.json.JSONArray

internal data class Route(val peer: String, val grant: String, val scope: String) {
    init { uuid(peer); uuid(grant); uuid(scope) }
    val key get() = "$peer/$grant/$scope"
    val prefix get() = "$key/"
    fun binding(local: Long, remote: Long) = "$prefix$local/$remote"
}

internal class Frame private constructor(val kind: String, val from: String, val to: String,
                                         val grant: String, val scope: String, val fields: JSONArray) {
    val route get() = Route(from, grant, scope)
    fun format() = json(1,kind,from,to,grant,scope,fields).toString()
    fun reply(kind: String, vararg fields: Any?) = make(kind,to,from,grant,scope,*fields)

    companion object {
        private val sizes = mapOf("WANT" to 5, "BEGIN" to 9, "PAGE" to 4, "PAGE_ACK" to 3, "FINISH" to 3,
            "COMMIT_ACK" to 6, "CANCEL" to 1, "REVOKE" to 0)
        fun make(kind: String, from: String, to: String, grant: String, scope: String, vararg fields: Any?) =
            Frame(kind,uuid(from),uuid(to),uuid(grant),uuid(scope),json(*fields)).also {
                require(it.fields.length() == sizes[kind])
            }

        fun decode(raw: String, max: Int): Frame {
            require(raw.toByteArray().size <= max)
            val body = JSONArray(raw)
            require(body.length() == 7 && body.long(0) == 1L)
            return Frame(body.text(1),uuid(body.text(2)),uuid(body.text(3)),uuid(body.text(4)),uuid(body.text(5)),
                body.getJSONArray(6)).also {
                require(it.fields.length() == sizes[it.kind] && it.format() == raw)
            }
        }
    }
}

internal data class Want(val request: String, val receiver: Long, val source: Long,
                         val anchor: String, val allowed: List<String>) {
    fun frame(actor: String, route: Route): Frame =
        Frame.make("WANT",actor,route.peer,route.grant,route.scope,request,receiver,source,anchor,JSONArray(allowed))

    companion object {
        fun read(frame: Frame): Want = frame.fields.let {
            require(frame.kind == "WANT")
            Want(uuid(it.text(0)),it.long(1),it.long(2),proof(it.text(3)),
                strings(it.getJSONArray(4).toString()).onEach(::uuid))
        }
    }
}

internal data class Manifest(val request: String, val id: String, val source: Long, val receiver: Long,
                             val base: String, val anchor: String, val count: Long,
                             val pages: Long, val root: String) {
    fun frame(want: Frame): Frame = want.reply("BEGIN",request,id,source,receiver,base,anchor,count,pages,root)

    companion object {
        fun read(frame: Frame): Manifest = frame.fields.let {
            require(frame.kind == "BEGIN")
            Manifest(uuid(it.text(0)),uuid(it.text(1)),it.long(2),it.long(3),proof(it.text(4)),proof(it.text(5)),
                it.long(6),it.long(7),proof(it.text(8))).also { data ->
                require(data.count >= 0 && data.pages in 0..data.count && (data.count == 0L) == (data.pages == 0L))
            }
        }
    }
}

internal fun proof(text: String): String = text.also {
    require(it == EMPTY || it.matches(Regex("[a-f0-9]{64}")))
}
