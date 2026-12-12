package com.prsocial.app

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.prsocial.app.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val apiKey = BuildConfig.API_KEY
        binding.tvStatus.text = if (apiKey.isNotEmpty()) {
            "API configurée avec succès"
        } else {
            "Clé API manquante"
        }
    }
}
