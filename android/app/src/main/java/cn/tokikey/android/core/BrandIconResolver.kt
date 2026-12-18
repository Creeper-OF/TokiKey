package cn.tokikey.android.core

enum class BrandMark {
    GITHUB, GOOGLE, YOUTUBE, MICROSOFT, APPLE, CLOUDFLARE, STEAM, DISCORD,
    TELEGRAM, BILIBILI, X_TWITTER, GITLAB, AWS, BINANCE, OKX, PROTON,
    INSTAGRAM, REDDIT, TWITCH, NINTENDO, XBOX, PLAYSTATION, VERCEL, DOCKER,
    DROPBOX, FIGMA, NOTION, OPENAI, CLAUDE, ALIYUN, TENCENT, WECHAT,
    HUAWEI, XIAOMI, NETEASE, BAIDU, JD, TIKTOK, FEISHU, MIHOYO,
    EPIC, BLIZZARD, RIOT, UBISOFT, ROBLOX, PAYPAL, STRIPE, COINBASE,
    FACEBOOK, LINKEDIN, SLACK, BITWARDEN, ONEPASSWORD, SYNOLOGY, FNOS,
    BAOTA, TAILSCALE, MEGA, WORDPRESS, NPM, JETBRAINS, ORACLE,
    DIGITALOCEAN, NETLIFY, GITEE, BITBUCKET, BYBIT, KRAKEN, EA, ZOOM,
    PROXMOX, LINUX_SSH,
}

data class BrandIconSpec(
    val mark: BrandMark,
    val displayName: String,
    val bgHex: Long,
    val fgHex: Long = 0xFFFFFFFFL,
    val badgeText: String = "",
)

private data class BrandRule(
    val spec: BrandIconSpec,
    val substrings: List<String> = emptyList(),
    val exactTokens: List<String> = emptyList(),
    val emailDomains: List<String> = emptyList(),
)

object BrandIconResolver {
    fun hasCustomAvatar(icon: String?): Boolean =
        !icon.isNullOrBlank() && icon.trim().startsWith("data:image/", ignoreCase = true)

    fun resolve(
        issuer: String,
        account: String = "",
        group: String = "",
        tokenType: TokenType = TokenType.TOTP,
    ): BrandIconSpec? {
        matchField(issuer)?.let { return it }
        matchAccountEmailDomain(account)?.let { return it }
        matchField(account)?.let { return it }
        matchField(group)?.let { return it }
        if (tokenType == TokenType.STEAM) {
            return RULES.firstOrNull { it.spec.mark == BrandMark.STEAM }?.spec
        }
        return null
    }

    private fun matchAccountEmailDomain(account: String): BrandIconSpec? {
        val at = account.lastIndexOf('@')
        if (at < 0 || at >= account.lastIndex) return null
        val domain = account.substring(at + 1).trim().lowercase()
        if (domain.isEmpty()) return null
        for (rule in RULES) {
            for (d in rule.emailDomains) {
                if (domain == d || domain.endsWith(".$d")) return rule.spec
            }
        }
        return matchField(domain.substringBefore('.'))
    }

    private fun matchField(raw: String): BrandIconSpec? {
        val text = raw.trim().lowercase()
        if (text.isEmpty()) return null
        val tokens = text.split(TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }.toSet()

        // Prefer exact-token match first, then longest substring match
        for (rule in RULES) {
            if (rule.exactTokens.any { it in tokens }) return rule.spec
        }
        var bestSpec: BrandIconSpec? = null
        var bestLen = 0
        for (rule in RULES) {
            for (kw in rule.substrings) {
                if (kw.length > bestLen && text.contains(kw)) {
                    bestLen = kw.length
                    bestSpec = rule.spec
                }
            }
        }
        return bestSpec
    }

    private val TOKEN_SPLIT_REGEX = Regex("[\\s_\\-./:@()\\[\\]|,，。·+]+")

    private val RULES: List<BrandRule> = listOf(
        BrandRule(BrandIconSpec(BrandMark.GITHUB, "GitHub", 0xFF181717), listOf("github"), listOf("gh")),
        BrandRule(BrandIconSpec(BrandMark.YOUTUBE, "YouTube", 0xFFFF0000), listOf("youtube", "油管"), listOf("yt", "ytb")),
        BrandRule(BrandIconSpec(BrandMark.GOOGLE, "Google", 0xFFFFFFFF, 0xFF4285F4), listOf("google", "gmail", "谷歌", "gcp"), emailDomains = listOf("gmail.com", "googlemail.com", "google.com")),
        BrandRule(BrandIconSpec(BrandMark.MICROSOFT, "Microsoft", 0xFF1F242D), listOf("microsoft", "outlook", "hotmail", "office365", "onedrive", "azure", "微软", "live.com"), listOf("ms", "msft"), listOf("outlook.com", "hotmail.com", "live.com", "msn.com", "microsoft.com")),
        BrandRule(BrandIconSpec(BrandMark.APPLE, "Apple", 0xFF1D1D1F), listOf("apple", "icloud", "苹果"), emailDomains = listOf("icloud.com", "me.com", "mac.com")),
        BrandRule(BrandIconSpec(BrandMark.CLOUDFLARE, "Cloudflare", 0xFFF38020), listOf("cloudflare", "赛博菩萨"), listOf("cf")),
        BrandRule(BrandIconSpec(BrandMark.STEAM, "Steam", 0xFF171A21), listOf("steam", "蒸汽平台")),
        BrandRule(BrandIconSpec(BrandMark.DISCORD, "Discord", 0xFF5865F2), listOf("discord"), listOf("dc")),
        BrandRule(BrandIconSpec(BrandMark.TELEGRAM, "Telegram", 0xFF26A5E4), listOf("telegram", "电报", "纸飞机"), listOf("tg")),
        BrandRule(BrandIconSpec(BrandMark.BILIBILI, "Bilibili", 0xFFFB7299), listOf("bilibili", "哔哩哔哩", "b站", "小破站")),
        BrandRule(BrandIconSpec(BrandMark.X_TWITTER, "X / Twitter", 0xFF0F1419), listOf("twitter", "推特"), listOf("x")),
        BrandRule(BrandIconSpec(BrandMark.GITLAB, "GitLab", 0xFF292961), listOf("gitlab")),
        BrandRule(BrandIconSpec(BrandMark.GITEE, "Gitee", 0xFFC71D23, badgeText = "G"), listOf("gitee", "码云")),
        BrandRule(BrandIconSpec(BrandMark.BITBUCKET, "Bitbucket", 0xFF0052CC, badgeText = "BB"), listOf("bitbucket")),
        BrandRule(BrandIconSpec(BrandMark.AWS, "AWS", 0xFF232F3E, 0xFFFF9900), listOf("amazon", "aws", "亚马逊")),
        BrandRule(BrandIconSpec(BrandMark.BINANCE, "Binance", 0xFF181A20, 0xFFF0B90B), listOf("binance", "币安")),
        BrandRule(BrandIconSpec(BrandMark.OKX, "OKX", 0xFF111111), listOf("okx", "okex", "欧易")),
        BrandRule(BrandIconSpec(BrandMark.COINBASE, "Coinbase", 0xFF0052FF), listOf("coinbase")),
        BrandRule(BrandIconSpec(BrandMark.BYBIT, "Bybit", 0xFF1A1C22, 0xFFF7A600, "BY"), listOf("bybit")),
        BrandRule(BrandIconSpec(BrandMark.KRAKEN, "Kraken", 0xFF5741D9, badgeText = "KR"), listOf("kraken")),
        BrandRule(BrandIconSpec(BrandMark.PROTON, "Proton", 0xFF6D4AFF), listOf("proton", "protonmail"), emailDomains = listOf("proton.me", "protonmail.com", "pm.me")),
        BrandRule(BrandIconSpec(BrandMark.INSTAGRAM, "Instagram", 0xFFE4405F), listOf("instagram", "ins"), listOf("ig")),
        BrandRule(BrandIconSpec(BrandMark.REDDIT, "Reddit", 0xFFFF4500), listOf("reddit")),
        BrandRule(BrandIconSpec(BrandMark.TWITCH, "Twitch", 0xFF9146FF), listOf("twitch")),
        BrandRule(BrandIconSpec(BrandMark.NINTENDO, "Nintendo", 0xFFE60012), listOf("nintendo", "任天堂", "switch")),
        BrandRule(BrandIconSpec(BrandMark.XBOX, "Xbox", 0xFF107C10), listOf("xbox")),
        BrandRule(BrandIconSpec(BrandMark.PLAYSTATION, "PlayStation", 0xFF003791, badgeText = "PS"), listOf("playstation", "psn", "索尼", "sony"), listOf("ps", "ps5")),
        BrandRule(BrandIconSpec(BrandMark.EPIC, "Epic Games", 0xFF2A2A2A, badgeText = "EP"), listOf("epicgames", "epic")),
        BrandRule(BrandIconSpec(BrandMark.BLIZZARD, "Battle.net", 0xFF00AEFF, badgeText = "BN"), listOf("blizzard", "battle.net", "battlenet", "暴雪", "战网")),
        BrandRule(BrandIconSpec(BrandMark.RIOT, "Riot Games", 0xFFD13639, badgeText = "RT"), listOf("riot", "valorant", "拳头", "瓦罗兰特")),
        BrandRule(BrandIconSpec(BrandMark.UBISOFT, "Ubisoft", 0xFF0070FF, badgeText = "UB"), listOf("ubisoft", "uplay", "育碧")),
        BrandRule(BrandIconSpec(BrandMark.EA, "EA", 0xFFFF4747, badgeText = "EA"), listOf("electronic arts", "origin"), listOf("ea")),
        BrandRule(BrandIconSpec(BrandMark.ROBLOX, "Roblox", 0xFF232527), listOf("roblox")),
        BrandRule(BrandIconSpec(BrandMark.MIHOYO, "miHoYo", 0xFF3B82F6, badgeText = "米"), listOf("mihoyo", "hoyoverse", "hoyolab", "米哈游", "原神", "星穹铁道", "绝区零")),
        BrandRule(BrandIconSpec(BrandMark.OPENAI, "OpenAI", 0xFF10A37F), listOf("openai", "chatgpt")),
        BrandRule(BrandIconSpec(BrandMark.CLAUDE, "Claude", 0xFFD97757, badgeText = "AI"), listOf("claude", "anthropic")),
        BrandRule(BrandIconSpec(BrandMark.VERCEL, "Vercel", 0xFF0A0A0A), listOf("vercel")),
        BrandRule(BrandIconSpec(BrandMark.NETLIFY, "Netlify", 0xFF00AD9F, badgeText = "NL"), listOf("netlify")),
        BrandRule(BrandIconSpec(BrandMark.DOCKER, "Docker", 0xFF2496ED, badgeText = "DK"), listOf("docker")),
        BrandRule(BrandIconSpec(BrandMark.DROPBOX, "Dropbox", 0xFF0061FF), listOf("dropbox")),
        BrandRule(BrandIconSpec(BrandMark.FIGMA, "Figma", 0xFF1E1E1E), listOf("figma")),
        BrandRule(BrandIconSpec(BrandMark.NOTION, "Notion", 0xFF191919, badgeText = "N"), listOf("notion")),
        BrandRule(BrandIconSpec(BrandMark.SLACK, "Slack", 0xFF4A154B, badgeText = "#"), listOf("slack")),
        BrandRule(BrandIconSpec(BrandMark.FACEBOOK, "Facebook", 0xFF1877F2, badgeText = "f"), listOf("facebook", "meta", "脸书"), listOf("fb")),
        BrandRule(BrandIconSpec(BrandMark.LINKEDIN, "LinkedIn", 0xFF0A66C2, badgeText = "in"), listOf("linkedin", "领英")),
        BrandRule(BrandIconSpec(BrandMark.PAYPAL, "PayPal", 0xFF003087, badgeText = "PP"), listOf("paypal", "贝宝")),
        BrandRule(BrandIconSpec(BrandMark.STRIPE, "Stripe", 0xFF635BFF, badgeText = "S"), listOf("stripe")),
        BrandRule(BrandIconSpec(BrandMark.BITWARDEN, "Bitwarden", 0xFF175DDC), listOf("bitwarden", "vaultwarden")),
        BrandRule(BrandIconSpec(BrandMark.ONEPASSWORD, "1Password", 0xFF0094F5), listOf("1password", "onepassword")),
        BrandRule(BrandIconSpec(BrandMark.TAILSCALE, "Tailscale", 0xFF1F242D), listOf("tailscale")),
        BrandRule(BrandIconSpec(BrandMark.SYNOLOGY, "Synology", 0xFF0068B7, badgeText = "群"), listOf("synology", "群晖", "dsm")),
        BrandRule(BrandIconSpec(BrandMark.FNOS, "飞牛 fnOS", 0xFF1677FF), listOf("fnos", "飞牛", "fnnas", "trim")),
        BrandRule(BrandIconSpec(BrandMark.BAOTA, "宝塔面板", 0xFF20A53A, badgeText = "宝"), listOf("baota", "aapanel", "宝塔"), listOf("bt")),
        BrandRule(BrandIconSpec(BrandMark.PROXMOX, "Proxmox", 0xFFE57000, badgeText = "PVE"), listOf("proxmox", "pve")),
        BrandRule(BrandIconSpec(BrandMark.ALIYUN, "阿里云", 0xFFFF6A00, badgeText = "阿"), listOf("aliyun", "alibaba", "alibabacloud", "阿里云", "阿里", "淘宝", "支付宝", "alipay"), emailDomains = listOf("aliyun.com")),
        BrandRule(BrandIconSpec(BrandMark.WECHAT, "微信", 0xFF07C160), listOf("wechat", "weixin", "微信")),
        BrandRule(BrandIconSpec(BrandMark.TENCENT, "腾讯 / QQ", 0xFF0052D9, badgeText = "腾"), listOf("tencent", "qcloud", "腾讯云", "腾讯", "qq邮箱"), listOf("qq"), listOf("qq.com", "foxmail.com")),
        BrandRule(BrandIconSpec(BrandMark.HUAWEI, "华为", 0xFFCF0A2C, badgeText = "华"), listOf("huawei", "华为")),
        BrandRule(BrandIconSpec(BrandMark.XIAOMI, "小米", 0xFFFF6900, badgeText = "mi"), listOf("xiaomi", "小米", "hyperos"), listOf("mi")),
        BrandRule(BrandIconSpec(BrandMark.NETEASE, "网易", 0xFFD43C33, badgeText = "网"), listOf("netease", "网易", "163邮箱", "126邮箱"), emailDomains = listOf("163.com", "126.com", "yeah.net")),
        BrandRule(BrandIconSpec(BrandMark.BAIDU, "百度", 0xFF2932E1, badgeText = "度"), listOf("baidu", "百度")),
        BrandRule(BrandIconSpec(BrandMark.JD, "京东", 0xFFE1251B, badgeText = "JD"), listOf("jingdong", "京东"), listOf("jd")),
        BrandRule(BrandIconSpec(BrandMark.TIKTOK, "抖音 / TikTok", 0xFF161823, badgeText = "♪"), listOf("tiktok", "douyin", "抖音", "bytedance", "字节")),
        BrandRule(BrandIconSpec(BrandMark.FEISHU, "飞书", 0xFF3370FF, badgeText = "飞"), listOf("feishu", "lark", "飞书")),
        BrandRule(BrandIconSpec(BrandMark.MEGA, "MEGA", 0xFFD9272E, badgeText = "M"), listOf("mega.nz", "mega")),
        BrandRule(BrandIconSpec(BrandMark.WORDPRESS, "WordPress", 0xFF21759B, badgeText = "W"), listOf("wordpress")),
        BrandRule(BrandIconSpec(BrandMark.NPM, "npm", 0xFFCB3837, badgeText = "npm"), listOf("npmjs"), listOf("npm")),
        BrandRule(BrandIconSpec(BrandMark.JETBRAINS, "JetBrains", 0xFF1D1D1F, badgeText = "JB"), listOf("jetbrains", "intellij")),
        BrandRule(BrandIconSpec(BrandMark.ORACLE, "Oracle", 0xFFF80000, badgeText = "OR"), listOf("oracle", "甲骨文")),
        BrandRule(BrandIconSpec(BrandMark.DIGITALOCEAN, "DigitalOcean", 0xFF0080FF, badgeText = "DO"), listOf("digitalocean")),
        BrandRule(BrandIconSpec(BrandMark.ZOOM, "Zoom", 0xFF2D8CFF, badgeText = "ZM"), listOf("zoom")),
        BrandRule(BrandIconSpec(BrandMark.LINUX_SSH, "Linux / SSH", 0xFF2E3440, badgeText = ">_"), listOf("ssh", "linux", "ubuntu", "debian", "vps", "server", "服务器")),
    )
}
