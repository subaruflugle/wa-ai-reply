package com.subaruflugle.waaireply

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Sign-in and sign-up with a username and a password. Nothing replies without an account. */
class LoginActivity : AppCompatActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var username: EditText
    private lateinit var password: EditText
    private lateinit var state: TextView
    private lateinit var signIn: MaterialButton
    private lateinit var signUp: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        username = findViewById(R.id.username)
        password = findViewById(R.id.password)
        state = findViewById(R.id.loginState)
        signIn = findViewById(R.id.signInButton)
        signUp = findViewById(R.id.signUpButton)

        signIn.setOnClickListener { submit(create = false) }
        signUp.setOnClickListener { submit(create = true) }
    }

    private fun submit(create: Boolean) {
        val name = username.text.toString().trim()
        val secret = password.text.toString()
        if (name.isBlank() || secret.isBlank()) {
            show(getString(R.string.login_empty), warn = true)
            return
        }
        setBusy(true)
        show(getString(R.string.login_working), warn = false)
        scope.launch {
            val result = if (create) {
                AuthClient.signUp(this@LoginActivity, name, secret)
            } else {
                AuthClient.signIn(this@LoginActivity, name, secret)
            }
            when (result) {
                is AuthClient.Result.Ok -> {
                    password.setText("")
                    show(getString(R.string.login_ok, result.username), warn = false)
                    ReplyService.start(this@LoginActivity)
                    finish()
                }
                is AuthClient.Result.Fail -> {
                    setBusy(false)
                    show(result.message, warn = true)
                }
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        signIn.isEnabled = !busy
        signUp.isEnabled = !busy
        findViewById<View>(R.id.loginProgress).visibility = if (busy) View.VISIBLE else View.GONE
    }

    private fun show(message: String, warn: Boolean) {
        state.text = message
        state.setTextColor(getColor(if (warn) R.color.warn else R.color.ok))
        state.visibility = View.VISIBLE
    }
}
