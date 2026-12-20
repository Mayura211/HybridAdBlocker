package com.hybridblock.adblocker

import android.app.Application
import com.google.android.material.color.DynamicColors
import com.hybridblock.adblocker.core.AppSettings
import com.hybridblock.adblocker.core.RuleRepository
import com.hybridblock.adblocker.core.Stats

class HybridApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppSettings.init(this)
        Stats.init(this)
        RuleRepository.init(this)
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}
