package com.screenocr.monitor.firebase

import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.*
import com.google.firebase.messaging.FirebaseMessaging
import com.screenocr.monitor.model.AppConfig
import com.screenocr.monitor.utils.PreferencesManager

/** Firebase is optional until this new application ID is registered in Firebase Console. */
class FirebaseSyncManager private constructor(private val context: android.content.Context) {
    private val prefsManager = PreferencesManager(context)
    private val firebaseAvailable = try {
        FirebaseApp.getInstance()
        true
    } catch (_: IllegalStateException) {
        false
    }
    private val auth: FirebaseAuth? = if (firebaseAvailable) runCatching { FirebaseAuth.getInstance() }.getOrNull() else null
    private val database: DatabaseReference? = if (firebaseAvailable) runCatching { FirebaseDatabase.getInstance().reference }.getOrNull() else null
    private var configListener: ValueEventListener? = null

    val userId: String? get() = auth?.currentUser?.uid

    companion object {
        @android.annotation.SuppressLint("StaticFieldLeak")
        private var instance: FirebaseSyncManager? = null
        private const val TAG = "FirebaseSyncManager"

        fun getInstance(context: android.content.Context): FirebaseSyncManager {
            return instance ?: synchronized(this) {
                instance ?: FirebaseSyncManager(context.applicationContext).also { instance = it }
            }
        }
    }

    var onConfigUpdated: ((AppConfig) -> Unit)? = null

    fun initialize(onReady: (String) -> Unit) {
        val firebaseAuth = auth
        if (firebaseAuth == null || database == null) {
            Log.i(TAG, "Firebase not configured for the Automator application ID; local mode enabled")
            onReady("Local mode — Firebase setup pending")
            return
        }
        if (firebaseAuth.currentUser == null) {
            firebaseAuth.signInAnonymously().addOnSuccessListener { result ->
                val uid = result.user?.uid ?: ""
                Log.d(TAG, "Signed in anonymously: $uid")
                setupFCM(uid)
                startSyncing(uid)
                onReady(uid)
            }.addOnFailureListener {
                Log.e(TAG, "Auth failed", it)
                onReady("Local mode — Firebase sign-in failed")
            }
        } else {
            val uid = firebaseAuth.currentUser!!.uid
            setupFCM(uid)
            startSyncing(uid)
            onReady(uid)
        }
    }

    private fun setupFCM(uid: String) {
        val db = database ?: return
        runCatching {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (task.isSuccessful) db.child("devices").child(uid).child("fcmToken").setValue(task.result)
            }
        }.onFailure { Log.w(TAG, "FCM unavailable", it) }
    }

    private fun startSyncing(uid: String) {
        val db = database ?: return
        val configRef = db.child("devices").child(uid).child("config")
        configRef.setValue(prefsManager.loadConfig())
        configListener = configRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val remoteConfig = snapshot.getValue(AppConfig::class.java) ?: return
                val localConfig = prefsManager.loadConfig()
                remoteConfig.selectedRegion = localConfig.selectedRegion
                remoteConfig.showBorder = localConfig.showBorder
                prefsManager.saveConfig(remoteConfig)
                onConfigUpdated?.invoke(remoteConfig)
            }
            override fun onCancelled(error: DatabaseError) {
                Log.e(TAG, "Config sync cancelled", error.toException())
            }
        })
    }

    fun pushConfig(config: AppConfig) {
        userId?.let { uid -> database?.child("devices")?.child(uid)?.child("config")?.setValue(config) }
    }

    fun pushAlert(message: String) {
        userId?.let { uid ->
            val alertRef = database?.child("devices")?.child(uid)?.child("alerts")?.push() ?: return
            alertRef.setValue(mapOf("message" to message, "timestamp" to ServerValue.TIMESTAMP))
        }
    }

    fun cleanup() {
        val uid = userId ?: return
        configListener?.let { database?.child("devices")?.child(uid)?.child("config")?.removeEventListener(it) }
    }

}
