package com.game.puzzle2048.info

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.game.puzzle2048.R
import com.google.android.material.appbar.MaterialToolbar

class InfoPageActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_MODE = "mode"
        private const val MODE_AUTHOR = "author"
        private const val MODE_AUDIT = "audit"

        fun createAuthorIntent(context: Context): Intent {
            return Intent(context, InfoPageActivity::class.java)
                .putExtra(EXTRA_MODE, MODE_AUTHOR)
        }

        fun createAuditIntent(context: Context): Intent {
            return Intent(context, InfoPageActivity::class.java)
                .putExtra(EXTRA_MODE, MODE_AUDIT)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_info_page)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        val headingView = findViewById<TextView>(R.id.infoHeading)
        val bodyView = findViewById<TextView>(R.id.infoBody)

        toolbar.setNavigationOnClickListener { finish() }

        when (intent.getStringExtra(EXTRA_MODE)) {
            MODE_AUDIT -> {
                toolbar.title = getString(R.string.info_audit_title)
                toolbar.subtitle = getString(R.string.info_audit_subtitle)
                headingView.setText(R.string.info_audit_heading)
                bodyView.setText(R.string.info_audit_body)
            }

            else -> {
                toolbar.title = getString(R.string.info_author_title)
                toolbar.subtitle = getString(R.string.info_author_subtitle)
                headingView.setText(R.string.info_author_heading)
                bodyView.setText(R.string.info_author_body)
            }
        }
    }
}