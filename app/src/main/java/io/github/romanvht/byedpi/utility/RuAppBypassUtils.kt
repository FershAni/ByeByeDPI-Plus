package io.github.romanvht.byedpi.utility

/**
 * Curated Android package IDs for major Russian banks, payment systems, marketplaces,
 * delivery, telecom carriers, and government portals that refuse to work or show
 * security warnings when Android reports an active TRANSPORT_VPN interface.
 *
 * Adding installed packages via VpnService.Builder.addDisallowedApplication() lets them
 * talk directly to the network so Android never exposes TRANSPORT_VPN to them.
 */
object RuAppBypassUtils {

    val RU_BYPASS_PACKAGES: Set<String> = linkedSetOf(
        // Russian banks & payments
        "ru.sberbankmobile",
        "ru.sberbankmobile_alpha",
        "ru.sberbank.sberbankid",
        "ru.sberbank.spasibo",
        "com.sberbank.sdbol",
        "com.idamob.tinkoff.android",
        "ru.tinkoff.investing",
        "ru.tinkoff.mb.biz",
        "ru.tinkoff.sme",
        "com.tinkoff.acquiring",
        "ru.alfabank.mobile.android",
        "ru.alfabank.oavdo.amc",
        "ru.alfadirect.app",
        "ru.vtb24.mobilebanking.android",
        "ru.vtb.mobilebank",
        "ru.vtb.android",
        "com.vtb.mobilebank",
        "ru.vtb.invest",
        "ru.gazprombank.android.mobilebank.app",
        "ru.gpb.business",
        "ru.raiffeisennews",
        "ru.raiffeisen.rmobile",
        "ru.sovcomcard.halva.v1",
        "logo.com.mbanking",
        "ru.psbank.business",
        "ru.rshb.dbo",
        "ru.mkb.mobile",
        "ru.uralsib.mb",
        "ru.letobank.Prometheus",
        "ru.mts.money",
        "ru.ozon.fintech.finance",
        "com.yandex.bank",
        "com.yandex.pay",
        "ru.yandex.money",
        "ru.bcs.bcsbank",
        "ru.akbars.mobile",
        "ru.bspb",
        "ru.homecredit.mycredit",
        "ru.otpbank.mobile",
        "ru.rencredit.app.mobile",
        "ru.rosbank.android",
        "ru.unicredit.android",
        "ru.sinara.bank",
        "ru.ubrr.dbo",
        "ru.nspk.mirpay",
        "ru.nspk.sbpay",

        // Russian marketplaces, retail & delivery
        "ru.ozon.app.android",
        "ru.ozon.app.android.lite",
        "ru.ozon.seller",
        "com.wildberries.ru",
        "ru.wildberries.seller",
        "ru.wb.pvz",
        "ru.beru.android",
        "ru.yandex.taxi",
        "ru.foodfox.client",
        "com.yandex.lavka",
        "ru.goods.marketplace",
        "ru.megamarket.marketplace",
        "ru.instamart",
        "com.avito.android",
        "com.lamoda.lite",
        "ru.aliexpress.buyer",
        "com.kazanexpress.app",
        "ru.dns.shop.android",
        "ru.mvideo.app",
        "ru.eldorado.mobile",
        "ru.citilink.app",
        "ru.detmir.android",
        "ru.samokat.app",
        "ru.vkusvill",
        "ru.pyaterochka.app.browser",
        "ru.tander.magnit",
        "ru.perekrestok.app",
        "com.lenta.app",
        "com.cdek.app",
        "ru.pochta.android",
        "ru.boxberry.app",

        // Russian government, tax & carrier self-care apps
        "ru.rostel",
        "ru.rostel.gosuslugi",
        "ru.gosuslugi.auto",
        "ru.gosuslugi.dom",
        "ru.gosuslugi.goskey",
        "ru.gosuslugi.culture",
        "ru.gosuslugi.pos",
        "ru.gosuslugi.biometrics",
        "ru.gosuslugi.pass",
        "ru.gosuslugi.mvd",
        "ru.esialk.mobile",
        "ru.nalog.lkfl",
        "com.gnivc.selfemployed",
        "ru.mos.app",
        "ru.mos.emias",
        "ru.mts.mymts",
        "ru.megafon.mlk",
        "ru.beeline.services",
        "ru.tele2.mytele2",
        "ru.yota.android",
    )

    /**
     * Computes the deduplicated set of disallowed packages for Android VpnService.Builder
     * in "disable" and "blacklist" modes. Never used in "whitelist" mode (where Android
     * forbids mixing addAllowedApplication and addDisallowedApplication).
     */
    fun computeDisallowedPackages(
        selfPackage: String,
        appListType: String,
        userApps: List<String>,
        bypassRuApps: Boolean,
    ): Set<String> {
        val result = LinkedHashSet<String>()
        if (appListType == "blacklist") {
            result.addAll(userApps)
        }
        if (bypassRuApps && (appListType == "disable" || appListType == "blacklist")) {
            result.addAll(RU_BYPASS_PACKAGES)
        }
        result.add(selfPackage)
        return result
    }
}
