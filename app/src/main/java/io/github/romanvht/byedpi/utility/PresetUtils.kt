package io.github.romanvht.byedpi.utility

import android.content.Context
import io.github.romanvht.byedpi.R

data class StrategyPreset(
    val title: String,
    val description: String,
    val command: String,
)

object PresetUtils {
    const val DEFAULT_UNIVERSAL_CMD =
        "-T3 -W2:2 " +
        "-Kq --udp-ttl 0 --quic-rand -l {blob:quic_google2} -a4 --quic-upgrade --udp-pad 32:1200:1300 -An " +
        "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 --fake-data2 {blob:quic_google2} --udp-fake2 3 -An " +
        "-Kh -V80 -Mh -s1+h -An " +
        "-Kt -r1+sl -d1 -d0+sl -At,r,s,c -Ls " +
        "-Kt -n www.google.com -Qr,d -l {blob:tls_google} -f-1 --autottl 2:3-12 -t6 -r1+sl -s0+sl -At,r,s,c -Ls " +
        "-Kt -n www.google.com -Qr,h -s0+s -f0+se --autottl 2:3-12 -t6 -At,r,s,c -Ls " +
        "-Kt -o1 -r-5+se"

    // Verified on Rostelecom (Android 16): full TCP window scaling (no --rcvbuf wscale=0
    // cap -> 50-72 Mbps YouTube GGC), handshake-scoped -T1.5:16384 -W0.8:2:16384 (never kills
    // active DASH video streams), QUIC VN reject + full UDP:443 drop (no stray QUIC 1-RTT
    // packets), C-engine DPI Happy Eyeballs racing (280 ms stagger) to OOB-free disorder+split
    // for Akamai/TikTok/VK/FB, pure TCP disorder+split (-d1 -s3+s, no -r1+sl) for SNI proxies
    // that reject split TLS records, and TTL-fake last.
    const val INSTANT_CMD =
        "-T1.5:16384 -W0.8:2:16384 " +
        "-Kq --drop-quic -An " +
        "-Ku -V443 --rst -An " +
        "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 -An " +
        "-Kh -V80 -Mh -s1+h -An " +
        "-Kt -o1 -s1+s -d3+s -r1+sl -At,s " +
        "-Kt -r1+sl -d1 -s3+s -At,s " +
        "-Kt -d1 -s3+s -At,s " +
        "-Kt -o1 -r1+sl -At,s " +
        "-Kt -n google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -r1+sl -f-1 -t6"

    // Previous built-in INSTANT_CMD revisions migrated automatically on upgrade without
    // touching user-customized commands.
    private val LEGACY_INSTANT_CMDS = setOf(
        // v3.3.1-max (lacked -Ku -V443 --rst for stray QUIC 1-RTT short-header packets)
        "-T1.5:16384 -W0.8:2:16384 " +
        "-Kq --drop-quic -An " +
        "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 -An " +
        "-Kh -V80 -Mh -s1+h -An " +
        "-Kt -o1 -s1+s -d3+s -r1+sl -At,s " +
        "-Kt -r1+sl -d1 -s3+s -At,s " +
        "-Kt -d1 -s3+s -At,s " +
        "-Kt -o1 -r1+sl -At,s " +
        "-Kt -n google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -r1+sl -f-1 -t6",
        // v3.3.0-max (lacked pure TCP -d1 -s3+s group without -r1+sl for SNI proxies)
        "-T1.5:16384 -W0.8:2:16384 " +
        "-Kq --drop-quic -An " +
        "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 -An " +
        "-Kh -V80 -Mh -s1+h -An " +
        "-Kt -o1 -s1+s -d3+s -r1+sl -At,s " +
        "-Kt -r1+sl -d1 -s3+s -At,s " +
        "-Kt -o1 -r1+sl -At,s " +
        "-Kt -n google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -r1+sl -f-1 -t6",
        // v3.2.0-max (had --rcvbuf 2048:262144 wscale=0 cap and uncapped -W0.8:2)
        "-T1.5 -W0.8:2 " +
        "-Kq --drop-quic -An " +
        "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 -An " +
        "-Kh -V80 -Mh -s1+h -An " +
        "-Kt -V443 -H {listfile:flowseal_google} --rcvbuf 2048:262144 -o1 -s1+s -d3+s -r1+sl -At,s " +
        "-Kt -V443 -H {listfile:flowseal_google} --rcvbuf 2048:262144 -r1+sl -d1 -s3+s -At,s " +
        "-Kt -V443 -H {listfile:flowseal_google} -n google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -r1+sl -f-1 -t6 -An " +
        "-Kt -o1 -s1+s -d3+s -r1+sl -At,s " +
        "-Kt -r1+sl -d1 -s3+s -At,s " +
        "-Kt -o1 -r1+sl -At,s " +
        "-Kt -n google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -r1+sl -f-1 -t6",
        // v3.1.0-max (uncapped -T1.5 -W0.8:2)
        "-T1.5 -W0.8:2 " +
        "-Kq --drop-quic -An " +
        "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 -An " +
        "-Kh -V80 -Mh -s1+h -An " +
        "-Kt -o1 -s1+s -d3+s -r1+sl -At,s " +
        "-Kt -r1+sl -d1 -s3+s -At,s " +
        "-Kt -o1 -r1+sl -At,s " +
        "-Kt -n google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -r1+sl -f-1 -t6",
    )

    fun upgradeLegacyInstantCmd(command: String): String {
        val trimmed = command.trim()
        return if (trimmed in LEGACY_INSTANT_CMDS) INSTANT_CMD else command
    }

    fun getPresets(context: Context): List<StrategyPreset> = listOf(
        StrategyPreset(
            title = context.getString(R.string.preset_instant_title),
            description = context.getString(R.string.preset_instant_desc),
            command = INSTANT_CMD,
        ),
        StrategyPreset(
            title = context.getString(R.string.preset_flowseal_universal_title),
            description = context.getString(R.string.preset_flowseal_universal_desc),
            command = DEFAULT_UNIVERSAL_CMD,
        ),
        StrategyPreset(
            title = context.getString(R.string.preset_mobile_drop_quic_title),
            description = context.getString(R.string.preset_mobile_drop_quic_desc),
            command =
                "-T2:16384 -W1.2:2:16384 " +
                "-Kq --drop-quic -An " +
                "-Ku -V443 --rst -An " +
                "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 --fake-data2 {blob:stun2} --udp-fake2 2 -An " +
                "-Kh -V80 -Mh -s1+h -An " +
                "-Kt -r1+sl -s0+sd -s3+sd -s-1+se -At,s " +
                "-Kt -d1 -s3+s -At,s " +
                "-Kt -o1 -r1+sl -d0+sl -At,s " +
                "-Kt -n www.google.com -Qr,d -l {blob:tls_sochi_park} -f-1 --autottl 2:3-10 -t5 -d1 -d0+sl --disorder-ttl 2",
        ),
        StrategyPreset(
            title = context.getString(R.string.preset_youtube_rcvbuf_title),
            description = context.getString(R.string.preset_youtube_rcvbuf_desc),
            command =
                "-T3 -W2:2 " +
                "-Kq --udp-ttl 0 --quic-rand -l {blob:quic_rutube} -a5 --quic-upgrade -An " +
                "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 -An " +
                "-Kh -V80 -Mh -s1+h -An " +
                "-Kt -V443 -H {listfile:flowseal_google} --rcvbuf 2048:262144 -n www.google.com -Qr,d -l {blob:tls_google3} -f-1 --autottl 2:3-12 -t6 -r1+sl -s0+sd -s3+sd -s-1+se " +
                "-At,r,s,c -Ls -Kt -H {listfile:flowseal_google} -r1+sl -d1 -d0+sl " +
                "-At,r,s,c -Ls -Kt -H {listfile:flowseal_google} -o1 -r-5+se -An " +
                "-Kt -r1+sl -d1 -d0+sl -At,r,s,c -Ls " +
                "-Kt -n www.google.com -Qr,d -l {blob:tls_sferum} -f-1 --autottl 2:3-10 -t5 -d1 -d0+sl -At,r,s,c -Ls " +
                "-Kt -o1 -r-5+se",
        ),
        StrategyPreset(
            title = context.getString(R.string.preset_aggressive_mobile_title),
            description = context.getString(R.string.preset_aggressive_mobile_desc),
            command =
                "-T2:16384 -W1.2:2:16384 " +
                "-Kq --drop-quic -An " +
                "-Ku -V443 --rst -An " +
                "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 -An " +
                "-Kh -V80 -Mh -s1+h -An " +
                "-Kt -d1 -s3+s -At,s " +
                "-Kt -d1 -d2+sd -d2+sl -d-3+se --disorder-ttl 3 -At,s " +
                "-Kt -n mail.ru -Qr,h -s0+s -f0+se --autottl 2:3-10 -t5 -At,s " +
                "-Kt -n www.google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -f-1 --autottl 2:3-10 -t5 -r1+sl -s0+sl -At,s " +
                "-Kt -n www.google.com -Qr,d -l {blob:tls_sochi_park} -f-1 -t4 -d1 -d0+sl --disorder-ttl 2",
        ),
        StrategyPreset(
            title = context.getString(R.string.preset_multittl_cascade_title),
            description = context.getString(R.string.preset_multittl_cascade_desc),
            command =
                "-T3 -W2:2 " +
                "-Kq --udp-ttl 0 --quic-rand -l {blob:quic_google2} -a4 --fake-data2 {blob:quic_google3} --udp-fake2 1 --udp-pad 32:1200:1300 -An " +
                "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 -An " +
                "-Kh -V80 -Mh -s1+h -An " +
                "-Kt -r1+sl -s0+sl -At,r,s,c -Ls " +
                "-Kt -d1 -d0+sl --disorder-ttl 2 -At,r,s,c -Ls " +
                "-Kt -n www.google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -f-1 --autottl 2:3-12 -t5 -r1+sl -At,r,s,c -Ls " +
                "-Kt -n www.google.com -Qr,d -l {blob:tls_max} -f-1 -t8 -r1+sl -At,r,s,c -Ls " +
                "-Kt -o1 -r-5+se",
        ),
        StrategyPreset(
            title = context.getString(R.string.preset_light_fast_title),
            description = context.getString(R.string.preset_light_fast_desc),
            command =
                "-T1.5:16384 -W0.8:2:16384 " +
                "-Kq --drop-quic -An " +
                "-Ku -V443 --rst -An " +
                "-Kd --udp-ttl 0 -l {blob:active_discord} -a5 -An " +
                "-Kh -V80 -Mh -s1+h -An " +
                "-Kt -r1+sl -s0+sl -s-1+se -At,s " +
                "-Kt -d1 -s3+s -At,s " +
                "-Kt -o1 -r1+sl -d0+sl",
        ),
    )
}
