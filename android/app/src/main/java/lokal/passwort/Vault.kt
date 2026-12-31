package lokal.passwort

import app.keemobile.kotpass.constants.BasicField
import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.database.*
import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.database.modifiers.*
import app.keemobile.kotpass.errors.CryptoError
import app.keemobile.kotpass.models.*
import org.json.JSONObject
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.text.Normalizer
import java.time.Instant
import java.util.UUID

data class ListInfo(val id: UUID, val name: String)
data class Item(
    val id: UUID? = null, val listId: UUID? = null, val trashed: Boolean = false, val title: String = "", val username: String = "",
    val password: String = "", val url: String = "", val extraUrls: List<String> = emptyList(), val notes: String = "", val modified: Long = 0,
) { override fun toString() = "Item($id)" } // Passwoerter nie versehentlich protokollieren

data class NasConfig(val address: String, val folder: String, val user: String, val password: String, val at: Long = System.currentTimeMillis()) { override fun toString() = "NasConfig" }
class Pin(val salt: String, val hash: String, val at: Long) {
    fun matches(code: String) = java.security.MessageDigest.isEqual(derive(code, salt).toByteArray(), hash.toByteArray())
    companion object {
        private fun derive(code: String, salt: String): String = java.util.Base64.getEncoder().encodeToString(javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(javax.crypto.spec.PBEKeySpec(code.toCharArray(), java.util.Base64.getDecoder().decode(salt), 200000, 256)).encoded)
        fun create(code: String, at: Long): Pin { val s = java.util.Base64.getEncoder().encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) }); return Pin(s, derive(code, s), at) }
        fun problem(c: String) = when { !Regex("[0-9]{4}").matches(c) -> "Der Zahlencode braucht genau 4 Zahlen."; c.toSet().size == 1 || c in "0123456789" || c in "9876543210" -> "Dieser Zahlencode ist zu leicht zu erraten."; else -> null }
    }
}
class WrongCode : Exception("Der Code ist falsch.")
class Damaged : Exception("Die Tresor-Datei ist beschädigt oder kein KDBX-Tresor.")

/** Unveraenderlicher Stand des Tresors; jede Aenderung liefert einen neuen. */
class Vault(private val db: KeePassDatabase.Ver4x) {
    private val meta get() = db.content.meta
    private val root get() = db.content.group
    private val trashId get() = meta.recycleBinUuid

    val lists: List<ListInfo> = buildList {
        if (root.entries.isNotEmpty()) add(ListInfo(root.uuid, "Ohne Liste"))
        fun walk(g: Group, path: String) { if (g.uuid == trashId) return; add(ListInfo(g.uuid, path + g.name)); g.groups.forEach { walk(it, "$path${g.name} / ") } }
        root.groups.forEach { walk(it, "") }
    }
    val items: List<Item> = buildList {
        fun walk(g: Group, t: Boolean) { val trash = t || g.uuid == trashId; g.entries.forEach { add(plain(it, g.uuid, trash)) }; g.groups.forEach { walk(it, trash) } }
        walk(root, false)
    }.sortedBy { it.title.lowercase() }

    private fun plain(e: Entry, list: UUID, trash: Boolean): Item {
        fun f(b: BasicField) = e.fields[b]?.content ?: ""
        return Item(e.uuid, list, trash, f(BasicField.Title), f(BasicField.UserName), f(BasicField.Password), f(BasicField.Url),
            e.fields.filterKeys { EXTRA.matches(it) }.values.map { it.content }.filter { it.isNotEmpty() }, f(BasicField.Notes), e.times?.lastModificationTime?.toEpochMilli() ?: 0)
    }

    private fun with(d: KeePassDatabase) = Vault(d as KeePassDatabase.Ver4x)

    private fun fields(i: Item) = buildList {
            add(BasicField.Title() to EntryValue.Plain(i.title)); add(BasicField.UserName() to EntryValue.Plain(i.username)); add(BasicField.Url() to EntryValue.Plain(i.url))
            add(BasicField.Notes() to EntryValue.Plain(i.notes)); add(BasicField.Password() to EntryValue.Encrypted(EncryptedValue.fromString(i.password)))
            i.extraUrls.filter { it.isNotBlank() }.forEachIndexed { n, u -> add((if (n == 0) "KP2A_URL" else "KP2A_URL_$n") to EntryValue.Plain(u)) }
    }
    fun save(i: Item): Vault {
        val fields = fields(i)
        val list = i.listId ?: lists.first().id
        if (i.id == null) return with(db.modifyGroup(list) { copy(entries = entries + Entry(uuid = UUID.randomUUID(), fields = EntryFields.createDefault() + fields)) })
        val changed = db.modifyEntry(i.id) { withHistory { copy(fields = EntryFields(this.fields.filterKeys { !EXTRA.matches(it) }) + fields) } }
        return with(changed).move(i.id, list)
    }
    /** Viele auf einmal (Google-Import). Schon vorhandene Logins werden uebersprungen. */
    fun addAll(list: UUID, new: List<Item>, byTitle: Boolean = false): Vault {
        fun key(i: Item) = listOf(i.url, i.username, i.password, if (byTitle) i.title else "", if (byTitle) i.notes else "")
        val seen = items.filter { !it.trashed }.map(::key).toMutableSet()
        val add = new.filter { seen.add(key(it)) }.map { Entry(uuid = UUID.randomUUID(), fields = EntryFields.createDefault() + fields(it)) }
        return if (add.isEmpty()) this else with(db.modifyGroup(list) { copy(entries = entries + add) })
    }
    fun moveAll(ids: Set<UUID>, list: UUID): Vault { val d = items.filter { it.id in ids && it.listId != list }.fold(db as KeePassDatabase) { d, i -> d.moveEntry(i.id!!, list) }; return if (d === db) this else with(d) }
    fun trashAll(ids: Set<UUID>): Vault { val first = items.firstOrNull { it.id in ids && !it.trashed } ?: return this; val v = trash(first.id!!); return v.moveAll(ids, v.trashId!!) }
    fun move(id: UUID, list: UUID) = if (items.find { it.id == id }?.listId == list) this else with(db.moveEntry(id, list))
    fun trash(id: UUID): Vault {
        trashId?.let { t -> if (db.getGroup { it.uuid == t } != null) return move(id, t) }
        val bin = Group.createRecycleBin("Papierkorb")
        return with(db.modifyParentGroup { copy(groups = groups + bin) }.modifyMeta { copy(recycleBinEnabled = true, recycleBinUuid = bin.uuid, recycleBinChanged = Instant.now()) }).move(id, bin.uuid)
    }
    fun destroy(id: UUID) = if (items.any { it.id == id && it.trashed }) with(db.removeEntry(id)) else this
    fun addList(name: String): Vault {
        val n = name.trim()
        require(n.isNotEmpty()) { "Bitte einen Namen eingeben." }
        require(lists.none { it.name.equals(n, true) }) { "Diese Liste gibt es schon." }
        return with(db.modifyParentGroup { copy(groups = groups + Group(uuid = UUID.randomUUID(), name = n)) })
    }

    // ---- NAS-Zugang und Zusammenfuehren (gleiche Regeln wie vault.js in der PC-App) ----
    val nas: NasConfig? = meta.customData[NAS]?.value?.let { runCatching { JSONObject(it).run { NasConfig(getString("address"), getString("folder"), getString("user"), getString("password"), getLong("at")) } }.getOrNull() }
    fun withNas(c: NasConfig?) = with(db.modifyMeta { copy(customData = if (c == null) customData - NAS else customData + (NAS to CustomDataValue(JSONObject().put("address", c.address).put("folder", c.folder).put("user", c.user).put("password", c.password).put("at", c.at).toString(), Instant.now()))) })
    /** Zahlencode des Handys: nur als Pruefwert im verschluesselten Tresor. Den Tresor selbst oeffnet er nie. */
    val pin: Pin? = meta.customData[PIN]?.value?.let { runCatching { JSONObject(it).run { Pin(getString("salt"), getString("hash"), getLong("at")) } }.getOrNull() }
    fun withPin(code: String): Vault { Pin.problem(code)?.let { throw IllegalArgumentException(it) }; val p = Pin.create(code, maxOf(System.currentTimeMillis(), (pin?.at ?: 0) + 1)); return with(db.modifyMeta { copy(customData = customData + (PIN to CustomDataValue(JSONObject().put("salt", p.salt).put("hash", p.hash).put("at", p.at).toString(), Instant.now()))) }) }
    /** Zahlencode eines anderen Standes uebernehmen, zum Beispiel beim Einlesen einer alten Sicherung. */
    fun withPinOf(o: Vault): Vault = o.meta.customData[PIN]?.let { p -> with(db.modifyMeta { copy(customData = customData + (PIN to p)) }) } ?: this
    val rootId: UUID get() = root.uuid

    /** Kennung des Inhalts: gleich = nichts abzugleichen. */
    fun digest(): String {
        val out = sortedSetOf("n|${nas?.at ?: 0}", "p|${pin?.at ?: 0}")
        fun walk(g: Group, p: UUID?) { out += "g|${g.uuid}|$p|${sec(g.times?.locationChanged)}|${sec(g.times?.lastModificationTime)}|${g.name}"; g.entries.forEach { out += "e|${it.uuid}|${g.uuid}|${sec(it.times?.locationChanged)}|${sec(it.times?.lastModificationTime)}" }; g.groups.forEach { walk(it, g.uuid) } }
        walk(root, null); db.content.deletedObjects.forEach { out += "d|${it.id}" }
        return Session.hash(out.joinToString("\n").toByteArray())
    }

    fun merge(o: Vault): Vault = if (rootId == o.rootId) mergeSame(o) else {
        var v = this
        o.lists.forEach { l ->
            if (v.lists.none { it.name.equals(l.name, true) }) v = v.addList(l.name)
            val id = v.lists.first { it.name.equals(l.name, true) }.id
            o.items.filter { it.listId == l.id && !it.trashed && v.items.none { x -> !x.trashed && x.url == it.url && x.username == it.username && x.password == it.password } }.forEach { v = v.save(it.copy(id = null, listId = id)) }
        }
        if ((o.nas?.at ?: 0) > (v.nas?.at ?: 0)) v = v.withNas(o.nas)
        if ((o.pin?.at ?: 0) > (v.pin?.at ?: 0)) v = v.withPinOf(o)
        v
    }
    private class Node<T>(val value: T, val parent: UUID?)
    private fun mergeSame(o: Vault): Vault {
        val dead = (db.content.deletedObjects + o.db.content.deletedObjects).distinctBy { it.id }; val gone = dead.map { it.id }.toSet()
        fun flat(r: Group): Pair<LinkedHashMap<UUID, Node<Group>>, LinkedHashMap<UUID, Node<Entry>>> { val g = LinkedHashMap<UUID, Node<Group>>(); val e = LinkedHashMap<UUID, Node<Entry>>(); fun walk(x: Group, p: UUID?) { g[x.uuid] = Node(x, p); x.entries.forEach { e[it.uuid] = Node(it, x.uuid) }; x.groups.forEach { walk(it, x.uuid) } }; walk(r, null); return g to e }
        val (ag, ae) = flat(root); val (bg, be) = flat(o.root)
        fun times(a: TimeData?, moved: TimeData?) = a?.copy(locationChanged = moved?.locationChanged)
        val groups = (ag.keys + bg.keys).filter { it !in gone || it == rootId }.associateWith { k -> val a = ag[k]; val b = bg[k]; if (a == null) b!! else if (b == null) a else {
            val loc = if (sec(b.value.times?.locationChanged) > sec(a.value.times?.locationChanged)) b else a; val c = if (sec(b.value.times?.lastModificationTime) > sec(a.value.times?.lastModificationTime)) b.value else a.value
            Node(c.copy(times = times(c.times, loc.value.times)), loc.parent) } }.toMutableMap()
        val entries = (ae.keys + be.keys).filter { it !in gone }.associateWith { k -> val a = ae[k]; val b = be[k]; if (a == null) b!! else if (b == null) a else {
            val loc = if (sec(b.value.times?.locationChanged) > sec(a.value.times?.locationChanged)) b else a; val x = sec(a.value.times?.lastModificationTime); val y = sec(b.value.times?.lastModificationTime)
            val win = if (y > x) b.value else a.value; val lose = if (y > x) a.value else b.value
            val hist = (a.value.history + b.value.history + if (x != y) listOf(lose.copy(history = emptyList())) else emptyList()).distinctBy { sec(it.times?.lastModificationTime) }.filter { sec(it.times?.lastModificationTime) != maxOf(x, y) }.sortedBy { sec(it.times?.lastModificationTime) }
            Node(win.copy(times = times(win.times, loc.value.times), history = hist), loc.parent) } }
        // Kreise und Waisen (Liste anderswo geloescht) aufloesen, damit nie ein Eintrag verschwindet
        fun ok(k: UUID): Boolean { var c: UUID? = k; val seen = mutableSetOf<UUID>(); while (c != null && c != rootId) { if (!seen.add(c)) return false; c = groups[c]?.parent ?: return false }; return c == rootId }
        groups.keys.toList().filter { it != rootId && !ok(it) }.forEach { groups[it] = Node(groups[it]!!.value, rootId) }
        val bin = if (sec(o.meta.recycleBinChanged) > sec(meta.recycleBinChanged)) o.trashId else trashId
        val rescue = groups.entries.firstOrNull { it.value.parent == rootId && it.key != bin && it.key != trashId && it.key != o.trashId }?.key ?: rootId
        val byGroup = entries.values.map { n -> if (n.parent in groups) n else Node(n.value.copy(times = n.value.times?.copy(locationChanged = Instant.now())), rescue) }.groupBy({ it.parent }, { it.value })
        val kids = groups.entries.filter { it.key != rootId }.groupBy({ it.value.parent }, { it.value.value })
        fun build(g: Group): Group = g.copy(entries = byGroup[g.uuid].orEmpty(), groups = kids[g.uuid].orEmpty().map(::build))
        val custom = (meta.customData.keys + o.meta.customData.keys).associateWith { k -> val a = meta.customData[k]; val b = o.meta.customData[k]; if (a == null) b!! else if (b == null) a else if (k == NAS) (if ((o.nas?.at ?: 0) > (nas?.at ?: 0)) b else a) else if (k == PIN) (if ((o.pin?.at ?: 0) > (pin?.at ?: 0)) b else a) else if (sec(b.lastModified) > sec(a.lastModified)) b else a }
        val c = db.copy(content = db.content.copy(meta = meta.copy(customData = custom, recycleBinUuid = bin), group = build(groups[rootId]!!.value), deletedObjects = dead))
        return with(c.modifyBinaries { o.db.binaries + it })
    }

    fun bytes(): ByteArray = ByteArrayOutputStream().also { db.encode(it) }.toByteArray()
    val credentials get() = db.credentials

    companion object {
        private const val NAS = "lpm.nas"; private const val PIN = "lpm.pin"
        private fun sec(i: Instant?) = i?.epochSecond ?: 0
        private val EXTRA = Regex("KP2A_URL(_\\d+)?")
        fun credentials(code: String) = Credentials.from(EncryptedValue.fromString(Normalizer.normalize(code, Normalizer.Form.NFC)))
        fun create(code: String): Vault {
            val bin = Group.createRecycleBin("Papierkorb"); val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val db = KeePassDatabase.Ver4x.create("Passwörter", Meta(name = "Passwörter", recycleBinEnabled = true, recycleBinUuid = bin.uuid, recycleBinChanged = Instant.now()), credentials(code))
            val kdf = KdfParameters.Argon2(KdfParameters.Argon2.Variant.Argon2id, salt.toByteString(), 1U, 64UL * 1024UL * 1024UL, 3UL, 0x13U, null, null)
            return Vault(db.copy(header = db.header.copy(kdfParameters = kdf), content = db.content.copy(group = db.content.group.copy(
                groups = listOf(bin) + listOf("Privat", "Geschäftlich").map { Group(uuid = UUID.randomUUID(), name = it) }))))
        }
        fun open(bytes: ByteArray, c: Credentials): Vault = try {
            Vault(KeePassDatabase.decode(bytes.inputStream(), c) as KeePassDatabase.Ver4x)
        } catch (e: CryptoError.InvalidKey) { throw WrongCode() } catch (e: Exception) { throw Damaged() }
        private const val ABC = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // ohne I, O, 0 und 1
        /** 20 zufaellige Zeichen (100 Bit) in Vierergruppen. */
        fun recoveryCode(): String { val r = SecureRandom(); return List(20) { ABC[r.nextInt(ABC.length)] }.chunked(4).joinToString("-") { it.joinToString("") } }
        /** Wiederherstellungscodes auch klein oder ohne Striche annehmen; andere Codes bleiben unveraendert. */
        fun typed(c: String): String { val x = c.uppercase().filter { it != '-' && it != ' ' }; return if (x.length == 20 && x.all { it in ABC } && Regex("[A-Za-z0-9 -]+").matches(c)) x.chunked(4).joinToString("-") else c }
        fun codeProblem(c: String) = when {
            c.length < 10 -> "Der Code braucht mindestens 10 Zeichen."
            c.toSet().size < 5 -> "Der Code besteht aus zu wenigen verschiedenen Zeichen."
            c.lowercase() in "01234567890123456789 abcdefghijklmnopqrstuvwxyz qwertzuiop" || Regex("^(passwor[td]|qwert)", RegexOption.IGNORE_CASE).containsMatchIn(c) -> "Der Code ist zu leicht zu erraten."
            else -> null
        }
        fun generate(length: Int = 20): String {
            val r = SecureRandom(); val sets = listOf("abcdefghijkmnpqrstuvwxyz", "ABCDEFGHJKLMNPQRSTUVWXYZ", "23456789", "!#$%&*+-=?@_"); val all = sets.joinToString("")
            return (sets.map { it[r.nextInt(it.length)] } + List(length - sets.size) { all[r.nextInt(all.length)] }).shuffled(r).joinToString("")
        }
    }
}
