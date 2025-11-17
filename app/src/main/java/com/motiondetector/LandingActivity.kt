package com.motiondetector

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.motiondetector.databinding.ActivityLandingBinding

class LandingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLandingBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLandingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupClickListeners()
    }

    private fun setupClickListeners() {
        binding.multiDeviceCard.setOnClickListener {
            // Navigate to Lobby Activity (existing multi-device flow)
            startActivity(Intent(this, LobbyActivity::class.java))
        }

        binding.singleDeviceCard.setOnClickListener {
            // Navigate directly to MainActivity with single device mode flag
            val intent = Intent(this, MainActivity::class.java)
            intent.putExtra("SINGLE_DEVICE_MODE", true)
            startActivity(intent)
        }
    }
}
