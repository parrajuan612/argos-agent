package co.intact.argos.testclient

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import co.intact.argos.agent.api.ArgosAgentApi
import co.intact.argos.agent.api.IArgosAgent

/**
 * Hace bind al agente y llama getApiVersion(). Escribe el resultado en pantalla y en logcat
 * (etiqueta ArgosTestClient) para que scripts/verify-f1.sh lo verifique.
 */
class MainActivity : Activity() {
    private lateinit var output: TextView
    private var bound = false
    private var agent: IArgosAgent? = null

    private val connection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName,
                service: IBinder,
            ) {
                val result =
                    try {
                        val bound = IArgosAgent.Stub.asInterface(service)
                        agent = bound
                        "RESULT=OK apiVersion=${bound.apiVersion}"
                    } catch (e: SecurityException) {
                        "RESULT=SECURITY_EXCEPTION ${e.message}"
                    }
                report(result)
            }

            override fun onServiceDisconnected(name: ComponentName) {
                agent = null
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        output = TextView(this).apply { setPadding(48, 48, 48, 48) }
        val maintenance =
            Button(this).apply {
                setText(R.string.request_maintenance)
                setOnClickListener {
                    try {
                        agent?.requestMaintenance()
                    } catch (e: SecurityException) {
                        report("RESULT=SECURITY_EXCEPTION ${e.message}")
                    }
                }
            }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(output)
                addView(maintenance)
            },
        )
        bound = bindService(ArgosAgentApi.bindIntent(), connection, Context.BIND_AUTO_CREATE)
        if (!bound) report("RESULT=BIND_FAILED")
    }

    override fun onDestroy() {
        if (bound) unbindService(connection)
        super.onDestroy()
    }

    private fun report(result: String) {
        val line = "$packageName $result"
        Log.i(TAG, line)
        output.text = line
    }

    private companion object {
        const val TAG = "ArgosTestClient"
    }
}
