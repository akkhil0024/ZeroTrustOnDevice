package com.deducethelogic.zerotrust
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature

internal fun hashBytes(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
internal fun signBytes(k: PrivateKey,b: ByteArray) = Signature.getInstance("SHA256withECDSA").apply { initSign(k); update(b) }.sign()
internal fun verifyBytes(k: PublicKey,b: ByteArray,s: ByteArray) = runCatching { Signature.getInstance("SHA256withECDSA").apply { initVerify(k); update(b) }.verify(s) }.getOrDefault(false)
internal data class HumanApproval(val actionHash: String,val expires: Long,val signature: ByteArray) {
    fun payload() = "ztod-human-v1|$actionHash|$expires".toByteArray(Charsets.UTF_8)
    fun valid(action: SignedAction,key: PublicKey,now: Long) = expires == action.expires && now < expires &&
        actionHash == hashBytes(action.payload()) && verifyBytes(key,payload(),signature)
    companion object {
        fun issue(action: SignedAction,key: PrivateKey): HumanApproval {
            val a = HumanApproval(hashBytes(action.payload()),action.expires,byteArrayOf())
            return a.copy(signature=signBytes(key,a.payload()))
        }
    }
}
internal class ApprovalLedger(context: Context,private val signing: PrivateKey,private val verifying: PublicKey):
    SQLiteOpenHelper(context,"ztod-evidence.db",null,1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE consumed (nonce TEXT PRIMARY KEY)")
        db.execSQL("CREATE TABLE evidence (seq INTEGER PRIMARY KEY, body TEXT NOT NULL, signature BLOB NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase,oldVersion:Int,newVersion:Int) { error("unsupported migration") }
    private fun head(db: SQLiteDatabase): Pair<Long,String> {
        var seq=0L; var previous="0".repeat(64)
        db.rawQuery("SELECT seq,body,signature FROM evidence ORDER BY seq",null).use { c ->
            while(c.moveToNext()) {
                val body=c.getString(1); val sig=c.getBlob(2)
                check(c.getLong(0)==seq+1 && body.startsWith("${seq+1}|$previous|") && verifyBytes(verifying,body.toByteArray(Charsets.UTF_8),sig))
                seq++; previous=hashBytes(body.toByteArray(Charsets.UTF_8))
            }
        }
        return seq to previous
    }
    private fun append(db: SQLiteDatabase,action: SignedAction,decision: String) {
        val (seq,prev)=head(db)
        val body="${seq+1}|$prev|${System.currentTimeMillis()}|${hashBytes(action.payload())}|$decision"
        db.execSQL("INSERT INTO evidence VALUES (?,?,?)",arrayOf(seq+1,body,signBytes(signing,body.toByteArray(Charsets.UTF_8))))
    }
    fun reject(action: SignedAction) {
        val db=writableDatabase; db.beginTransaction()
        try { append(db,action,"human_rejected"); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }
    fun execute(action: SignedAction,approval: HumanApproval,approvalKey: PublicKey,agentKey: PublicKey,principal: LocalPrincipal,agent: LocalAgent): LocalResult {
        val db=writableDatabase; db.beginTransaction()
        try {
            head(db)
            val result=if (!approval.valid(action,approvalKey,System.currentTimeMillis()/1000)) agent.reject("invalid_human_approval")
            else SignedGateway(agentKey,principal,agent,{nonce,_ ->
                db.rawQuery("SELECT nonce FROM consumed WHERE nonce=?",arrayOf(nonce)).use { c ->
                    if(c.moveToFirst()) false else { db.execSQL("INSERT INTO consumed VALUES (?)",arrayOf(nonce)); true }
                }
            }).execute(action)
            append(db,action,(if(result.allowed) "allow:" else "deny:")+result.reason)
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
    }
    fun verify(): Pair<Long,String> = head(readableDatabase)
}
