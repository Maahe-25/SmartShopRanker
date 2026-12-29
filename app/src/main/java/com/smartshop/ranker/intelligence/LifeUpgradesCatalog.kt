package com.smartshop.ranker.intelligence

import com.smartshop.ranker.domain.HkLocalConnector
import com.smartshop.ranker.domain.LifeUpgradeItem
import com.smartshop.ranker.domain.ProactiveFeedCard

object LifeUpgradesCatalog {
    val tenAcceptedLies = listOf(
        LifeUpgradeItem("Hauling a 1.5–2.5 kg laptop just for a big screen", "Micro-OLED AR Display Glasses", "micro oled AR display glasses", 1800.0, "65–90 g virtual monitor projected anywhere from your phone or mini-PC."),
        LifeUpgradeItem("Carrying heavy metal keys on a keyring", "NFC/UWB Smart Lock & Smart Ring", "NFC smart lock fingerprint", 450.0, "Biometric and digital-key entry without serrated brass that can be copied or lost."),
        LifeUpgradeItem("Sleeping on a flat, rigid mattress in stale air", "Active-Cooling Layer & CO₂ Air Exchanger", "active cooling mattress pad", 900.0, "Regulates bed temperature and indoor fresh-air ventilation automatically."),
        LifeUpgradeItem("Sitting on a 200 g leather wallet full of cards", "Ultra-Slim MagSafe Card Sleeve", "slim rfid wallet magsafe", 80.0, "Keep only 1 backup card while tokenized NFC handles daily tap-to-pay."),
        LifeUpgradeItem("Clamping 250–380 g ANC headphones all day", "Sub-5 g ANC Earbuds / Open-Ear Frame", "open ear bone conduction earphones", 220.0, "Calls and noise isolation with almost zero head or neck fatigue."),
        LifeUpgradeItem("Walking across dark rooms to flip dumb switches", "mmWave Presence Sensor & Circadian Light", "mmwave presence sensor smart light", 120.0, "Detects breathing/stillness and adjusts brightness automatically."),
        LifeUpgradeItem("50-min water-heavy wash cycles for lightly worn shirts", "Localized Steam-Refresh / Ultrasonic Cleaner", "portable clothes steam sanitizer", 350.0, "Deodorizes and refreshes daily wear in ~15 minutes with minimal water."),
        LifeUpgradeItem("Driving a 2-ton car for a 3 km city trip", "Foldable Sub-20 kg E-Scooter / E-Bike", "foldable lightweight electric scooter", 2400.0, "Higher door-to-door city speed for a fraction of the energy and parking cost."),
        LifeUpgradeItem("Sitting 8 hours at a fixed desk height", "Under-Desk Walking Pad", "under desk walking pad", 1100.0, "Eliminates lower-back compression while keeping your workflow moving."),
        LifeUpgradeItem("Bulky 140 W silicon bricks & liquid toiletries", "Pocket 140 W GaN Charger & Solid Wash Bars", "140w gan charger compact", 210.0, "Shrunk to pocket size with zero liquid leaks in airport security.")
    )

    val hkLocalConnectors = listOf(
        HkLocalConnector("OpenRice", "Dining & Queue", "Remote table queueing & restaurant reviews", "https://www.openrice.com/en/hongkong"),
        HkLocalConnector("THE GULU", "Queue Tickets", "Take restaurant queue tickets before arriving", "https://www.thegulu.com/"),
        HkLocalConnector("Keeta", "Food Delivery", "Compare HK delivery fees & ETA", "https://www.mykeeta.com/"),
        HkLocalConnector("HKMovie", "Cinema", "Check showtimes & seat availability across HK", "https://hkmovie6.com/"),
        HkLocalConnector("Klook", "Activities & Rail", "Local tickets, Airport Express & tours", "https://www.klook.com/en-HK/")
    )

    fun defaultProactiveFeed(): List<ProactiveFeedCard> = listOf(
        ProactiveFeedCard("f1", "PRICE DROP", "GaN 140W Charger under HK$210", "Compact travel bricks are averaging lower this week — ideal upgrade from bulky silicon chargers.", "Hunt", "140w gan charger compact under 210"),
        ProactiveFeedCard("f2", "LIFE UPGRADE", "Try mmWave Presence Sensors", "Replace dumb wall switches with automatic circadian lighting sensors under HK$120.", "Hunt", "mmwave presence sensor smart light under 120"),
        ProactiveFeedCard("f3", "PRIVATE INBOX", "Agent Inbox: orders@smartshop.ai", "Forward e-receipts to track return windows without granting full Gmail OAuth access.", "Open Vault", "vault")
    )
}
