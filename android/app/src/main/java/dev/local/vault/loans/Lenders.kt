package dev.local.vault.loans

/** Common Indian lenders: display name, words people type for it, and a brand color for the lettermark tile. */
data class Lender(val name: String, val aliases: List<String>, val color: Long, val mark: String, val domain: String = "")

object Lenders {
    val ALL = listOf(
        Lender("Axis Bank", listOf("axis"), 0xFF97144D, "AX", "axisbank.com"),
        Lender("HDFC Bank", listOf("hdfc"), 0xFF004C8F, "HD", "hdfcbank.com"),
        Lender("ICICI Bank", listOf("icici"), 0xFFAE282E, "IC", "icicibank.com"),
        Lender("SBI", listOf("sbi", "state bank"), 0xFF22409A, "SBI", "sbi.co.in"),
        Lender("Kotak Mahindra Bank", listOf("kotak"), 0xFFED1C24, "KO", "kotak.com"),
        Lender("Bajaj Finance", listOf("bajaj"), 0xFF0072BC, "BJ"),
        Lender("IDFC FIRST Bank", listOf("idfc"), 0xFF9C1D26, "ID"),
        Lender("Yes Bank", listOf("yes bank", "yes"), 0xFF0055A4, "YB"),
        Lender("IndusInd Bank", listOf("indusind"), 0xFF8B1D41, "IB"),
        Lender("Punjab National Bank", listOf("pnb", "punjab"), 0xFFA6192E, "PNB"),
        Lender("Bank of Baroda", listOf("bob", "baroda"), 0xFFF15A29, "BOB"),
        Lender("Canara Bank", listOf("canara"), 0xFF0091D5, "CB"),
        Lender("Union Bank of India", listOf("union"), 0xFFE31E24, "UB"),
        Lender("Bank of India", listOf("boi", "bank of india"), 0xFFF47920, "BOI"),
        Lender("Indian Bank", listOf("indian bank"), 0xFF1B3E8F, "IN"),
        Lender("IDBI Bank", listOf("idbi"), 0xFF00836C, "IDBI"),
        Lender("Federal Bank", listOf("federal"), 0xFF1C3F94, "FB"),
        Lender("RBL Bank", listOf("rbl"), 0xFF21409A, "RBL"),
        Lender("Bandhan Bank", listOf("bandhan"), 0xFFE2231A, "BB"),
        Lender("AU Small Finance Bank", listOf("au bank", "au small", "au"), 0xFF6D2077, "AU"),
        Lender("Tata Capital", listOf("tata"), 0xFF0E4A86, "TC"),
        Lender("Mahindra Finance", listOf("mahindra"), 0xFFE31837, "MF"),
        Lender("Muthoot Finance", listOf("muthoot"), 0xFFC8102E, "MU"),
        Lender("Manappuram Finance", listOf("manappuram"), 0xFF009245, "MP"),
        Lender("LIC Housing Finance", listOf("lic"), 0xFF0A3E8D, "LIC"),
        Lender("Aditya Birla Capital", listOf("aditya", "birla", "abc"), 0xFFC5203E, "AB"),
        Lender("Hero FinCorp", listOf("hero"), 0xFFE21E26, "HF"),
        Lender("Shriram Finance", listOf("shriram"), 0xFF00529B, "SF"),
        Lender("Cholamandalam Finance", listOf("chola", "cholamandalam"), 0xFF1F4E9C, "CH"),
        Lender("L&T Finance", listOf("l&t", "lnt", "l and t"), 0xFF0B3C7D, "LT"),
        Lender("Poonawalla Fincorp", listOf("poonawalla"), 0xFF263B80, "PF"),
        Lender("Piramal Finance", listOf("piramal"), 0xFF00589F, "PI"),
    )

    fun byName(name: String): Lender? = ALL.firstOrNull { it.name.equals(name, ignoreCase = true) }
}
