package com.alad.app.core.network

/**
 * Compact, additive source-language disambiguation for English/Russian speech
 * translated into Czech/Slovak. Existing localization and domain phrasebooks
 * remain unchanged and authoritative.
 */
internal object SourceContextGlossaryInstructions {

    fun forTarget(languageCode: String): String = when (
        languageCode.lowercase().substringBefore('-')
    ) {
        "cs" -> COMMON_SOURCE_RULES + "\n\n" + CZECH_SOURCE_EXAMPLES
        "sk" -> COMMON_SOURCE_RULES + "\n\n" + SLOVAK_SOURCE_EXAMPLES
        else -> ""
    }

    private val COMMON_SOURCE_RULES = """
        CONTEXTUAL SOURCE GLOSSARY — ADDITIVE, NOT A REPLACEMENT

        Apply these examples only when the spoken source really is English or
        Russian. Do not assume the source language: identify what is audible,
        including possible code-switching. Use the whole clause, previous turns,
        grammar, delivery, speaker relationship and active subject. These are
        alternative senses, never automatic word-for-word substitutions.
        Keep all existing localization and domain terminology already supplied.

        ENGLISH PHRASAL VERBS
        - "figure out" = understand/solve; "work out" = solve, turn out or exercise;
          "get over" = recover/overcome; "get by" = manage with what is available.
        - "take off" = take flight, remove clothing or become successful;
          "take out" = remove, eliminate or invite someone out; "take over" =
          assume control; "pull off" = succeed at something difficult.
        - "back out" = withdraw; "call out" = challenge publicly or point out;
          "turn down" = refuse or lower; "put up with" = tolerate;
          "run into" = meet unexpectedly or collide with.
        - "blow up" = explode, get angry, become famous or enlarge; "break down" =
          malfunction, break emotionally or analyse; "hold up" = delay, endure
          or rob; "hang out" = spend time; "crash at my place" = sleep at my home.
        Keep the action, object and result distinct. Do not invent a meaning
        because a particle appears in a familiar expression.

        ENGLISH POLYSEMY AND INTERNET SPEECH
        - "sick" can mean ill, disgusting or impressive; "nasty" can mean unpleasant,
          brutal or exceptionally skillful; "cold" can describe temperature,
          cruelty or an impressive move.
        - "fine" can mean okay, excellent or a penalty; "right" can mean correct,
          the opposite of left or a legal entitlement; "out" can mean absent,
          eliminated, unconscious, revealed or finished.
        - "down" can mean lower, sad, willing, knocked down or eliminated;
          "charge" can mean accuse, bill, power a battery or attack; "run" can
          mean operate, manage, compete or move on foot.
        - Expressions such as "cooked", "locked in", "salty", "pressed",
          "low-key", "high-key", "no cap", "say less", "bet", "based", "rizz",
          "rent-free", "NPC" and "I'm dead" depend on speaker, age and scene.
          Translate intent; do not inject fashionable slang into every line.

        RUSSIAN PARTICLES AND SPOKEN MEANING
        - "давай" can invite, command, agree, encourage, suggest or say goodbye;
          "ну" can be hesitation, emphasis, impatience or filler; "ладно" can
          mean okay, enough, never mind or goodbye. Choose the conversational
          function, not a fixed equivalent.
        - "ничего себе" signals surprise/admiration; "да ну" can express disbelief
          or refusal; "ну его" can dismiss an idea. Russian verbal aspect matters:
          preserve whether an action is ongoing, repeated, attempted or completed.
        - "блин" is usually mild; "пофиг" means not caring; "влом" means not
          feeling like doing something; "фигня" can be nonsense or something poor.
        - "жесть" signals something extreme/shocking; "капец" can signal disaster,
          frustration or astonishment; "угар" is hilarious/absurd fun; "рофл" is
          joking/trolling; "кринж" is embarrassment; "зашквар" is disgrace.
          These are not interchangeable.
        - "стрёмно" can mean scary, suspicious or awkward; "мутить" can mean
          arrange something, date/flirt or scheme; "подстава" is a setup/betrayal;
          "развод" can mean scam or divorce; "слился" can mean backed out,
          disappeared, quit or was eliminated.
        - "забить" can mean score, stop caring, give up or fill something;
          "попал" can mean got into trouble, arrived or hit a target;
          "снять" can mean remove, film, rent, withdraw or take down.
        Preserve the source's profanity level. Do not turn mild slang into a
        strong swear word or soften deliberately harsh speech.

        GAMING SENSES
        Distinguish "downed" from dead, "knocked" from eliminated, "revived" from
        respawned, and a team wipe from an ordinary defeat. "Cracked" can praise
        a highly skilled player; "broken" can describe an overpowered item/build.
        "Carry" can mean support a teammate or win largely because of one player;
        "throw" can mean a serious mistake or losing a match; "clutch" is a
        decisive high-pressure moment. "Camp", "rat", "third-party" and "one-shot"
        have game-specific meanings only when the scene supports them.

        HUMOUR AND SUBTEXT
        Decide whether a line is sincere, sarcastic, teasing, hostile, flirtatious
        or deadpan from the words and surrounding exchange. Preserve the joke's
        target, callback, double meaning and intensity. Keep black/gallows humour
        at the source's level: do not sanitize, intensify, add graphic detail or
        explain it aloud. Figurative "I'm dead", "I'm dying", "kill me" and
        "I'm cooked" are not literal events without clear evidence.
    """.trimIndent()

    private val CZECH_SOURCE_EXAMPLES = """
        CZECH — CONTEXTUAL ENGLISH / RUSSIAN EXAMPLES
        ENGLISH
        - "you're cooked" = "jsi v háji / je po tobě / máš problém";
          "locked in" = "jsem plně soustředěný / jedu naplno";
          "crash out" = "vybouchnout / udělat blbost", but "usnout/přespat"
          when it means sleep.
        - "no cap" = "bez keců / fakt"; "say less" = "jasně, chápu";
          "bet" = "platí / beru"; "my bad" = "moje chyba";
          "that's cold" = "to je drsný / pěkně krutý" about behaviour.
        - "he ate" can mean "naprosto zazářil" in performance slang, not
          "najedl se"; "I'm weak/dead" can mean "umírám smíchy / já nemůžu".
        RUSSIAN
        - "пофиг" = "je mi to fuk"; "влом" = "nechce se mi";
          "стрёмно" = "je to divný / mám z toho blbý pocit / je to děsivý".
        - "зашквар" = "ostuda / trapas"; "рофл" = "sranda / trollení";
          "угар" = "hrozná sranda"; "кринж" = "trapárna";
          "подстава" = "podraz / nastražená léčka".
        - "мутить" = "něco zařídit / s někým chodit / něco kout";
          "движ" = "dění / akce / party"; "накосячил" = "zvoral to";
          "слился" = "vycouval / zmizel / vzdal to"; "забить" =
          "dát gól / hodit to za hlavu / vykašlat se na to".
        FALSE FRIENDS
        - English "actual" = "skutečný", not "aktuální"; Russian "актуальный"
          normally means "současný / relevantní", not "skutečný".
        - English "magazine" is usually "časopis"; Russian "магазин" is a shop,
          except in a weapon context. English "fabric" is "látka/tkanina";
          Russian "фабрика" is a factory. "Sympathetic" = "soucitný/chápavý";
          "симпатичный" usually means "atraktivní / příjemný".
        Prefer natural spoken Czech and preserve diacritics.
    """.trimIndent()

    private val SLOVAK_SOURCE_EXAMPLES = """
        SLOVAK — CONTEXTUAL ENGLISH / RUSSIAN EXAMPLES
        ENGLISH
        - "you're cooked" = "si v háji / máš problém / je po tebe";
          "locked in" = "som naplno sústredený / idem naplno";
          "crash out" = "vybuchnúť / spraviť hlúposť", but "zaspať/prespať"
          when it means sleep.
        - "no cap" = "bez srandy / fakt"; "say less" = "jasné, chápem";
          "bet" = "platí / beriem"; "my bad" = "moja chyba";
          "that's cold" = "to je drsné / poriadne kruté" about behaviour.
        - "he ate" can mean "úplne zažiaril" in performance slang, not
          "najedol sa"; "I'm weak/dead" can mean "umieram od smiechu".
        RUSSIAN
        - "пофиг" = "je mi to jedno / je mi to fuk"; "влом" = "nechce sa mi";
          "стрёмно" = "je to čudné / mám z toho zlý pocit / je to desivé".
        - "зашквар" = "hanba / trapas"; "рофл" = "sranda / trollovanie";
          "угар" = "veľká sranda"; "кринж" = "trápnosť";
          "подстава" = "podraz / nastražená pasca".
        - "мутить" = "niečo vybaviť / s niekým chodiť / niečo kuť";
          "движ" = "dianie / akcia / párty"; "накосячил" = "pokazil to";
          "слился" = "vycúval / zmizol / vzdal to"; "забить" =
          "streliť gól / hodiť to za hlavu / vykašľať sa na to".
        FALSE FRIENDS AND NATIVE SLOVAK
        - English "actual" = "skutočný", not "aktuálny"; Russian "актуальный"
          normally means "súčasný / relevantný", not "skutočný".
        - English "magazine" is usually "časopis"; Russian "магазин" is a shop,
          except in a weapon context. English "fabric" is "látka/tkanina";
          Russian "фабрика" is a factory. "Sympathetic" = "súcitný/chápavý";
          "симпатичный" usually means "atraktívny / príjemný".
        Use authentic Slovak forms such as "robiť", "povedať", "vôbec",
        "pretože", "pekný", "chalan" and "dievča". Avoid Czechisms.
    """.trimIndent()
}
