package com.smartshop.ranker.intelligence

import com.smartshop.ranker.domain.HkLocalConnector
import com.smartshop.ranker.domain.LifeUpgradeItem
import com.smartshop.ranker.domain.ProactiveFeedCard

object LifeUpgradesCatalog {
    val tenAcceptedLies = listOf(
        LifeUpgradeItem(
            oldHabit = "Hauling a 1.5–2.5 kg laptop just for a big screen",
            upgradeName = "Micro-OLED AR Display Glasses",
            searchQuery = "micro oled AR display glasses",
            targetHkd = 1800.0,
            whyBetter = "65–90 g virtual monitor projected anywhere from your phone or mini-PC."
        ),
        LifeUpgradeItem(
            oldHabit = "Carrying heavy metal keys on a keyring",
            upgradeName = "NFC/UWB Smart Lock & Smart Ring",
            searchQuery = "NFC smart lock fingerprint",
            targetHkd = 450.0,
            whyBetter = "Biometric and digital-key entry without serrated brass that can be copied or lost."
        ),
        LifeUpgradeItem(
            oldHabit = "Sleeping on a flat, rigid mattress in stale air",
            upgradeName = "Active-Cooling Layer & CO₂ Air Exchanger",
            searchQuery = "active cooling mattress pad",
            targetHkd = 900.0,
            whyBetter = "Regulates bed temperature and indoor fresh-air ventilation automatically."
        ),
        LifeUpgradeItem(
            oldHabit = "Sitting on a 200 g leather wallet full of cards",
            upgradeName = "Ultra-Slim MagSafe Card Sleeve",
            searchQuery = "slim rfid wallet magsafe",
            targetHkd = 80.0,
            whyBetter = "Keep only 1 backup card while tokenized NFC handles daily tap-to-pay."
        ),
        LifeUpgradeItem(
            oldHabit = "Clamping 250–380 g ANC headphones all day",
            upgradeName = "Sub-5 g ANC Earbuds / Open-Ear Frame",
            searchQuery = "open ear bone conduction earphones",
            targetHkd = 220.0,
            whyBetter = "Calls and noise isolation with almost zero head or neck fatigue."
        ),
        LifeUpgradeItem(
            oldHabit = "Walking across dark rooms to flip dumb switches",
            upgradeName = "mmWave Presence Sensor & Circadian Light",
            searchQuery = "mmwave presence sensor smart light",
            targetHkd = 120.0,
            whyBetter = "Detects breathing/stillness and adjusts brightness automatically."
        ),
        LifeUpgradeItem(
            oldHabit = "50-min water-heavy wash cycles for lightly worn shirts",
            upgradeName = "Localized Steam-Refresh / Ultrasonic Cleaner",
            searchQuery = "portable clothes steam sanitizer",
            targetHkd = 350.0,
            whyBetter = "Deodorizes and refreshes daily wear in ~15 minutes with minimal water."
        ),
        LifeUpgradeItem(
            oldHabit = "Driving a 2-ton car for a 3 km city trip",
            upgradeName = "Foldable Sub-20 kg E-Scooter / E-Bike",
            searchQuery = "foldable lightweight electric scooter",
            targetHkd = 2400.0,
            whyBetter = "Higher door-to-door city speed for a fraction of the energy and parking cost."
        ),
        LifeUpgradeItem(
            oldHabit = "Sitting 8 hours at a fixed desk height",
            upgradeName = "Under-Desk Walking Pad",
            searchQuery = "under desk walking pad",
            targetHkd = 1100.0,
            whyBetter = "Eliminates lower-back compression while keeping your workflow moving."
        ),
        LifeUpgradeItem(
            oldHabit = "Bulky 140 W silicon bricks & liquid toiletries",
            upgradeName = "Pocket 140 W GaN Charger & Solid Wash Bars",
            searchQuery = "140w gan charger compact",
            targetHkd = 210.0,
            whyBetter = "Shrunk to pocket size with zero liquid leaks in airport security."
        )
    )

    val hkLocalConnectors = listOf(
        HkLocalConnector("OpenRice", "Dining & Queue", "Remote table queueing & restaurant reviews", "https://www.openrice.com/en/hongkong"),
        HkLocalConnector("THE GULU", "Queue Tickets", "Take restaurant queue tickets before arriving", "https://www.thegulu.com/"),
        HkLocalConnector("Keeta", "Food Delivery", "Compare HK delivery fees & ETA", "https://www.mykeeta.com/"),
        HkLocalConnector("HKMovie", "Cinema", "Check showtimes & seat availability across HK", "https://hkmovie6.com/"),
        HkLocalConnector("Klook", "Activities & Rail", "Local tickets, Airport Express & tours", "https://www.klook.com/en-HK/")
    )

    fun defaultProactiveFeed(): List<ProactiveFeedCard> = listOf(
        ProactiveFeedCard(
            id = "f1",
            category = "PRICE DROP",
            title = "GaN 140W Charger under HK$210",
            detail = "Compact travel bricks are averaging lower this week — ideal upgrade from bulky silicon chargers.",
            actionLabel = "Hunt",
            actionQuery = "140w gan charger compact under 210"
        ),
        ProactiveFeedCard(
            id = "f2",
            category = "LIFE UPGRADE",
            title = "Try mmWave Presence Sensors",
            detail = "Replace dumb wall switches with automatic circadian lighting sensors under HK$120.",
            actionLabel = "Hunt",
            actionQuery = "mmwave presence sensor smart light under 120"
        ),
        ProactiveFeedCard(
            id = "f3",
            category = "PRIVATE INBOX",
            title = "Agent Inbox: orders@smartshop.ai",
            detail = "Forward e-receipts to track return windows without granting full Gmail OAuth access.",
            actionLabel = "Open Vault",
            actionQuery = "vault"
        )
    )
}
