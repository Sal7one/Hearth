package com.sal7one.hearth.quest

import java.text.Normalizer
import java.util.Locale

/** Optional text-only adapter. The final history item is the learner's explicit Send. */
fun interface TutorConversation {
    suspend fun reply(language: String, history: List<TutorMessage>): TutorReply
}

data class TutorMessage(val learner: Boolean, val text: String)
data class TutorReply(
    val text: String,
    val english: String,
    val pronunciation: String = "",
    val feedback: String = "",
)

internal enum class TutorScene(val title: String) { Cafe("Café"), Trip("Day trip"), Chat("Free chat") }

internal data class TutorOption(val phrase: TutorReply, val next: TutorTurn)
internal data class TutorTurn(val prompt: TutorReply, val options: List<TutorOption> = emptyList()) {
    /** Accept dictation punctuation, unaccented keyboards and Mandarin pinyin. No substring guesses. */
    fun match(input: String): TutorOption? {
        val words = normalize(input)
        if (words.isEmpty()) return null
        return options.singleOrNull {
            words == normalize(it.phrase.text) || words == normalize(it.phrase.pronunciation)
        }
    }

    private fun normalize(input: String): String = Normalizer.normalize(input.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .filter { it.isLetterOrDigit() }
}

/** These are paired translations. Switching languages never routes lesson text to a service. */
internal fun tutorLesson(language: String, scene: TutorScene): TutorTurn {
    fun line(en: String, es: String, zh: String, pinyin: String, ru: String, ar: String) = when (language) {
        "es" -> TutorReply(es, en)
        "zh" -> TutorReply(zh, en, pinyin)
        "ru" -> TutorReply(ru, en)
        "ar" -> TutorReply(ar, en)
        else -> error("Unsupported practice language")
    }
    fun ask(prompt: TutorReply, a: TutorReply, b: TutorReply, nextA: TutorTurn, nextB: TutorTurn = nextA) =
        TutorTurn(prompt, listOf(TutorOption(a, nextA), TutorOption(b, nextB)))

    val water = line("Water, please.", "Agua, por favor.", "请给我水。", "Qǐng gěi wǒ shuǐ.", "Воды, пожалуйста.", "ماء من فضلك.")
    return when (scene) {
        TutorScene.Cafe -> {
            val extra = ask(
                line("Anything else?", "¿Algo más?", "还要别的吗？", "Hái yào bié de ma?", "Что-нибудь ещё?", "هل تريد شيئًا آخر؟"),
                line("No, thanks.", "No, gracias.", "不用了，谢谢。", "Bú yòng le, xièxie.", "Нет, спасибо.", "لا، شكرًا."),
                water,
                TutorTurn(line("Have a nice day!", "¡Que tengas un buen día!", "祝你今天愉快！", "Zhù nǐ jīntiān yúkuài!", "Хорошего дня!", "يومك سعيد!")),
                TutorTurn(line("Here's your water. See you!", "Aquí tienes agua. ¡Hasta luego!", "给你水。再见！", "Gěi nǐ shuǐ. Zàijiàn!", "Вот вода. До встречи!", "تفضل الماء. إلى اللقاء!")),
            )
            val where = ask(
                line("For here or to go?", "¿Para aquí o para llevar?", "在这儿喝还是带走？", "Zài zhèr hē háishi dàizǒu?", "Здесь или с собой?", "هنا أم في كوب سفري؟"),
                line("For here.", "Para aquí.", "在这儿喝。", "Zài zhèr hē.", "Здесь.", "هنا."),
                line("To go.", "Para llevar.", "带走。", "Dàizǒu.", "С собой.", "في كوب سفري."),
                extra,
            )
            val coffee = ask(
                line("With milk or black?", "¿Con leche o solo?", "加奶还是喝黑咖啡？", "Jiā nǎi háishi hē hēi kāfēi?", "С молоком или без?", "بالحليب أم من دونه؟"),
                line("With milk.", "Con leche.", "加奶。", "Jiā nǎi.", "С молоком.", "بالحليب."),
                line("Black.", "Solo.", "黑咖啡。", "Hēi kāfēi.", "Без молока.", "من دون حليب."),
                where,
            )
            val tea = ask(
                line("With lemon or mint?", "¿Con limón o con menta?", "加柠檬还是薄荷？", "Jiā níngméng háishi bòhe?", "С лимоном или с мятой?", "بالليمون أم بالنعناع؟"),
                line("With lemon.", "Con limón.", "加柠檬。", "Jiā níngméng.", "С лимоном.", "بالليمون."),
                line("With mint.", "Con menta.", "加薄荷。", "Jiā bòhe.", "С мятой.", "بالنعناع."),
                where,
            )
            ask(
                line("Hello! Coffee or tea?", "¡Hola! ¿Café o té?", "你好！咖啡还是茶？", "Nǐ hǎo! Kāfēi háishi chá?", "Здравствуйте! Кофе или чай?", "أهلًا! قهوة أم شاي؟"),
                line("Coffee, please.", "Un café, por favor.", "一杯咖啡，谢谢。", "Yì bēi kāfēi, xièxie.", "Кофе, пожалуйста.", "قهوة من فضلك."),
                line("Tea, please.", "Un té, por favor.", "一杯茶，谢谢。", "Yì bēi chá, xièxie.", "Чай, пожалуйста.", "شاي من فضلك."),
                coffee, tea,
            )
        }
        TutorScene.Trip -> {
            val picnic = ask(
                line("Should I bring water or juice?", "¿Llevo agua o zumo?", "我带水还是果汁？", "Wǒ dài shuǐ háishi guǒzhī?", "Взять воду или сок?", "هل أحضر ماء أم عصيرًا؟"),
                water,
                line("Juice, please.", "Zumo, por favor.", "请给我果汁。", "Qǐng gěi wǒ guǒzhī.", "Сок, пожалуйста.", "عصير من فضلك."),
                TutorTurn(line("I'll bring water. See you!", "Llevaré agua. ¡Nos vemos!", "我带水。回头见！", "Wǒ dài shuǐ. Huítóu jiàn!", "Возьму воду. До встречи!", "سأحضر الماء. إلى اللقاء!")),
                TutorTurn(line("I'll bring juice. See you!", "Llevaré zumo. ¡Nos vemos!", "我带果汁。回头见！", "Wǒ dài guǒzhī. Huítóu jiàn!", "Возьму сок. До встречи!", "سأحضر العصير. إلى اللقاء!")),
            )
            val time = ask(
                line("When do we leave?", "¿A qué hora salimos?", "我们几点出发？", "Wǒmen jǐ diǎn chūfā?", "Во сколько выходим?", "متى ننطلق؟"),
                line("At eight.", "A las ocho.", "八点。", "Bā diǎn.", "В восемь.", "الساعة الثامنة."),
                line("At nine.", "A las nueve.", "九点。", "Jiǔ diǎn.", "В девять.", "الساعة التاسعة."),
                picnic,
            )
            val park = ask(
                line("By bike or on foot?", "¿En bici o a pie?", "骑车还是走路？", "Qí chē háishi zǒulù?", "На велосипеде или пешком?", "بالدراجة أم مشيًا؟"),
                line("By bike.", "En bici.", "骑车。", "Qí chē.", "На велосипеде.", "بالدراجة."),
                line("On foot.", "A pie.", "走路。", "Zǒulù.", "Пешком.", "مشيًا."),
                time,
            )
            val museum = ask(
                line("By bus or by metro?", "¿En autobús o en metro?", "坐公交还是坐地铁？", "Zuò gōngjiāo háishi zuò dìtiě?", "На автобусе или на метро?", "بالحافلة أم بالمترو؟"),
                line("By bus.", "En autobús.", "坐公交。", "Zuò gōngjiāo.", "На автобусе.", "بالحافلة."),
                line("By metro.", "En metro.", "坐地铁。", "Zuò dìtiě.", "На метро.", "بالمترو."),
                time,
            )
            ask(
                line("Shall we go to the park or the museum?", "¿Vamos al parque o al museo?", "去公园还是去博物馆？", "Qù gōngyuán háishi qù bówùguǎn?", "Пойдём в парк или в музей?", "نذهب إلى الحديقة أم المتحف؟"),
                line("To the park.", "Al parque.", "去公园。", "Qù gōngyuán.", "В парк.", "إلى الحديقة."),
                line("To the museum.", "Al museo.", "去博物馆。", "Qù bówùguǎn.", "В музей.", "إلى المتحف."),
                park, museum,
            )
        }
        TutorScene.Chat -> TutorTurn(line("Hi! What shall we talk about?", "¡Hola! ¿De qué hablamos?", "你好！想聊什么？",
            "Nǐ hǎo! Xiǎng liáo shénme?", "Привет! О чём поговорим?", "أهلًا! عن ماذا نتحدث؟"))
    }
}
