package com.onyxlens.helix.spotify

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.onyxlens.helix.HelixApp
import com.onyxlens.helix.MainActivity
import com.onyxlens.helix.di.AppContainer

/** Non-UI trampoline for `<applicationId>://spotify-callback`; finishes immediately. */
class SpotifyCallbackActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as HelixApp).getOrCreateContainer { AppContainer.create(it) }
        SpotifyCallbackTrampoline.handle(
            dataString = intent?.dataString,
            sink = container.spotifyAuthService::onCallback,
            startMain = { flags ->
                startActivity(Intent(this, MainActivity::class.java).addFlags(flags))
            },
        )
        finish()
    }
}
