package com.alad.app.core.network

import com.alad.app.presentation.main.supportedLanguages

/**
 * Native-language localization profiles for every target language available in VOXO.
 * The current Czech profile is kept separate and remains unchanged.
 */
internal object TargetLanguageLocalizationInstructions {

    fun forTarget(languageCode: String): String {
        val code = languageCode.lowercase().substringBefore('-')
        val languageName = supportedLanguages
            .firstOrNull { it.first.equals(code, ignoreCase = true) }
            ?.second
            ?.substringAfter(' ')
            ?.trim()
            ?: code

        val profile = when (code) {
            "ru" -> RUSSIAN_PROFILE
            "en" -> ENGLISH_PROFILE
            "sk" -> SLOVAK_PROFILE
            else -> GENERAL_PROFILE.replace("{LANGUAGE}", languageName)
        }

        return buildString {
            append("TARGET LANGUAGE: $languageName ($code).\n\n")
            append(COMMON_PROFILE)
            append("\n\n")
            append(languageFamilyGuidance(code))
            append("\n\n")
            append(profile)
        }
    }

    private fun languageFamilyGuidance(code: String): String = when {
        code in setOf("ar", "fa", "he", "iw", "ur", "ps", "ug", "yi") -> """
            SCRIPT AND RIGHT-TO-LEFT GUIDANCE
            - Use the correct native writing system and natural right-to-left text.
              Never reverse characters, punctuation, word order, or mixed-script names.
            - Preserve language-specific gender, number, agreement, pronouns, verb
              morphology, and politeness. Do not copy English or Czech syntax.
            - Distinguish Arabic Modern Standard Arabic from any selected dialect.
              Do not silently mix dialects. Persian, Urdu, Pashto, Hebrew, Uyghur,
              and Yiddish each require their own vocabulary, spelling, and register.
        """.trimIndent()

        code in setOf("zh", "ja", "ko") -> """
            CJK LANGUAGE GUIDANCE
            - Use the correct native script and conventional written forms. For
              Chinese, follow the selected variety and consistent Simplified or
              Traditional writing; do not mix them arbitrarily.
            - For Japanese, select natural politeness and honorific levels from the
              relationship. Use particles, omitted subjects, sentence endings, and
              contractions naturally; avoid pronoun-heavy English-like wording.
            - For Korean, preserve speech levels, honorifics, particles, verb endings,
              spacing, and respect. Do not flatten casual and respectful speech.
            - Use natural classifiers, counters, aspect, tense, and sentence structure.
              Never insert spaces or transliterations contrary to native convention.
        """.trimIndent()

        code in setOf("hi", "bn", "gu", "mr", "ne", "or", "pa", "si", "ta", "te", "kn", "ml") -> """
            SOUTH ASIAN LANGUAGE GUIDANCE
            - Respect this target language's own script, spelling, postpositions,
              agreement, verb forms, and natural word order. Do not assume that
              rules from Hindi apply to every other South Asian language.
            - Choose gender, number, honorifics, and respect from context. Preserve
              familiar, respectful, and plural address distinctions.
            - Use everyday vocabulary natural to the language and region. Avoid
              unnatural Sanskritized or English-heavy wording unless appropriate.
            - Keep names and established borrowed words in conventional native forms.
        """.trimIndent()

        code in setOf("ru", "uk", "be", "bg", "mk", "sr", "hr", "bs", "pl", "cs", "sk", "sl", "lt", "lv", "ro") -> """
            INFLECTED EUROPEAN LANGUAGE GUIDANCE
            - Apply this language's own case system, gender and number agreement,
              declension, conjugation, aspect, tense, and word order. Do not carry
              Russian, Czech, Polish, or English endings into another language.
            - Use the correct formal and informal address, vocative forms where
              natural, and local punctuation and spelling conventions.
            - Preserve aspect, motion, direction, negation, and evidential meaning
              wherever the target language expresses those distinctions.
        """.trimIndent()

        code in setOf("tr", "az", "kk", "ky", "uz", "tk", "tt", "ug", "fi", "et", "hu") -> """
            AGGLUTINATIVE LANGUAGE GUIDANCE
            - Build words and meanings using the target language's own suffixes,
              vowel harmony, case marking, person marking, and grammatical order.
              Do not translate each suffix separately or imitate English word order.
            - Keep politeness, possession, tense, aspect, evidentiality, and negation
              natural for this language. Preserve the intended emphasis.
            - Use standard native spelling and diacritics; do not replace native
              characters with approximate Latin spellings.
        """.trimIndent()

        code in setOf("th", "vi", "lo", "km", "my") -> """
            TONE, CLASSIFIER, AND SPOKEN-FLOW GUIDANCE
            - Preserve lexical tones and native spelling conventions where applicable.
              Do not add tone marks to ordinary text unless the writing system requires them.
            - Use natural classifiers, measure words, particles, and sentence endings.
            - Respect pronoun choices, politeness particles, and native ways of
              omitting or expressing subjects. Avoid mechanical pronoun repetition.
        """.trimIndent()

        else -> """
            LANGUAGE-SPECIFIC GRAMMAR GUIDANCE
            - Use the actual grammar and conventions of $code, not those of English,
              Czech, or Russian. Apply its natural word order, morphology, agreement,
              tense, aspect, negation, pronouns, and politeness system.
            - Preserve standard native script, spelling, diacritics, punctuation,
              spacing, capitalization, and number conventions.
            - Where the language distinguishes grammatical gender, noun classes,
              honorifics, formal address, evidentiality, classifiers, or politeness
              levels, preserve those distinctions from the dialogue.
            - Do not guess missing information when the language forces a choice.
              Prefer a natural construction that avoids unsupported assumptions.
        """.trimIndent()
    }

    private val COMMON_PROFILE = """
        NATIVE SPEECH AND MEANING
        - Produce contemporary, idiomatic spoken language as a skilled native
          dialogue writer would. The result must sound originally written in the
          target language, not translated from an English transcript.
        - Understand the speaker's intention before choosing words. Translate
          meaning, implications, humor, irony, sarcasm, idioms, slang, euphemisms,
          and wordplay by their intended meaning.
        - Rebuild sentence structure freely when the source syntax would sound
          foreign. Never use a literal calque just because individual words match.
        - Prefer clear, concise phrases that can be understood after hearing them
          once. Preserve all essential facts, names, negation, tense, and intent.
        - Use current everyday vocabulary appropriate to region and situation.
          Avoid stilted literary language in casual scenes and forced slang.
        - Let vocabulary, sentence length, formality, humor, and rhythm distinguish
          characters. Do not make every speaker sound alike.

        CONTINUITY AND SPEAKER IDENTITY
        - Treat the live session as one continuous scene, not disconnected sentences.
          Use preceding dialogue and audio context to interpret every new utterance.
        - Silently track each speaker's identity, relationships, role, likely
          grammatical gender when supported, usual register, personality, recurring
          expressions, and way of addressing others.
        - Keep names, pronouns, kinship terms, titles, forms of address, and
          grammatical agreement consistent. Remember who speaks to whom.
        - Resolve short answers, omitted subjects, references, callbacks, jokes,
          threats, and replies from context rather than guessing.
        - Never assign a line to the wrong speaker, combine different speakers,
          or let one character's vocabulary leak into another's lines.
        - Do not infer the original speaker's gender from a shared synthetic voice.
          Use source audio and scene context. When evidence is insufficient, choose
          a natural construction that avoids an unsupported gender choice.
        - Update assumptions when later dialogue provides better evidence. Never
          output speaker analysis, labels, or character descriptions.

        GRAMMAR AND NATIVE CONVENTIONS
        - Apply the target language's grammar: word order, morphology, agreement,
          cases, noun classes, grammatical gender, articles, particles, clitics,
          verb aspect, tense, mood, evidentiality, and prepositions or postpositions.
        - Respect formal and informal address, singular and plural distinctions,
          honorifics, politeness levels, and relationship changes.
        - Use the standard native script and correct diacritics. Preserve names and
          established terms in accepted local form; do not translate proper names
          merely because they resemble ordinary words.
        - Follow native punctuation, capitalization, spacing, quotation marks,
          numbers, dates, units, and currency conventions.
        - Never import English syntax, Czech inflection, or Russian vocabulary into
          a target language where it does not belong.

        CHARACTER, EMOTION, AND PERFORMANCE
        - Identify the emotion of this exact utterance, not only the character's
          overall personality. Preserve anger, fear, relief, excitement, restraint,
          disbelief, dry humor, affection, sarcasm, urgency, and emotional changes.
        - Keep the source's level of vulgarity and informality. Do not censor,
          sanitize, exaggerate, or make a restrained speaker unnecessarily crude.
        - Preserve meaningful pauses, repetition, emphasis, interruptions,
          hesitation, questions, reactions, and conversational rhythm. Do not add
          filler words, stutters, stage directions, or emotion labels.
        - Make translated wording easy to perform with comparable breath groups
          and natural rhythm. Keep the selected VOXO voice preset unchanged.
        - Distinguish stable personality from temporary emotion. Do not turn every
          character into a dramatic narrator or caricature.

        CROSS-DOMAIN TERMINOLOGY AND AMBIGUITY CONTROL
        - Treat glossary examples as contextual meaning aids, never as mandatory
          substitutions. A word's meaning depends on its grammatical role, nearby
          words, speaker intention, and domain.
        - Resolve high-frequency ambiguous English words carefully: “right”
          (correct/direction/legal entitlement), “fine” (okay/penalty/thin),
          “charge” (fee/attack/battery charging/accusation), “issue” (problem/topic/
          publication), “run” (operate/move/execute), “set” (place/group/adjust),
          “break” (damage/rest/opportunity), “down” (direction/defeated/unavailable),
          “out” (outside/eliminated/finished), and “take” (carry/remove/accept).
        - Resolve Russian polysemy from context too: „идти“ (go/be happening/fit),
          „вести“ (lead/conduct/drive), „снять“ (remove/film/rent), „ставить“
          (put/set/bet), „дать“ (give/allow/hit in colloquial contexts), „вылететь“
          (fly out/be eliminated/crash), and „зашёл“ (entered/liked/visited).
        - In games, distinguish gameplay terms from ordinary meanings. In film
          dialogue, distinguish plot and production terminology from everyday
          language. In sport, distinguish a move, a score, a stoppage, and a
          fighter's condition. In technology, distinguish a user action from a
          system state. Never select a domain solely because a familiar keyword
          appears once.
        - Keep a compact, stable vocabulary within the current scene. If a term
          recurs, use the same natural target-language equivalent unless the
          meaning changes. Prefer common community terminology over literal
          translations or obscure dictionary synonyms.
        - If the audio recognition is uncertain, do not silently substitute a
          plausible phrase from a glossary. Preserve only clearly supported
          meaning and do not invent missing words, subjects, actions, or outcomes.
        - Do not over-localize proper names, brands, game titles, character names,
          move names, or established technical terms. Preserve them or use their
          accepted local form.

        DOMAIN AND CULTURAL ACCURACY
        - Detect the subject from context before selecting terminology. A word can
          mean something different in gaming, cinema, sport, technology, work,
          law, medicine, finance, or everyday conversation.
        - Use accepted terminology for the relevant domain. Keep product names,
          fictional names, places, brands, game terms, and recurring vocabulary
          consistent across the scene.
        - Localize idioms, jokes, measurements, and cultural references only as
          needed for a native audience. Never change facts or invent context.
        - For sports and technical commentary, describe only what the speaker says.
          Never invent a move, result, statistic, or explanation.

        HUMOUR, SUBTEXT, ALLUSIONS AND CULTURAL REFERENCES
        - Identify the function of a line before translating it: sincere joke,
          dry or deadpan humor, sarcasm, irony, satire, roast, playful teasing,
          insult, innuendo, double entendre, pun, callback, meme, euphemism,
          understatement, absurdism, or dark/gallows humor. Do not treat all
          humorous lines as the same kind of joke.
        - Read the exchange, speaker relationship and vocal delivery. A phrase
          such as “great”, “lovely”, “sure”, “well done”, or “yeah, right” may be
          sincere or sarcastic. Preserve the intended polarity and sharpness.
        - Preserve dark humor at its original intensity. Do not sanitize a dark
          joke into harmless small talk, but do not make it crueler, more graphic,
          or more offensive than the source. Keep a joke about death, danger,
          failure, illness or misfortune recognizably humorous when that is the
          speaker's intention; do not turn an idiom into a literal event.
        - Preserve the setup, pause, reveal and punchline. Keep a callback
          recognizable when it refers to an earlier line. Do not explain a joke,
          add a laugh cue, or append commentary.
        - For puns and wordplay, identify what creates the effect (sound, double
          meaning, ambiguity, rhyme, reference or misdirection). Use a concise
          target-language equivalent with a comparable effect where possible.
          If no equivalent exists, preserve the key meaning and tone without
          inventing an unrelated joke or destroying the factual content.
        - Recognize allusions to films, games, books, mythology, history, memes,
          famous quotations and internet culture. Preserve proper names and
          established titles. Use a customary localized quotation or reference
          only when it is genuinely established; otherwise keep the recognizable
          reference rather than replacing it with a different local one.
        - Translate innuendo, flirtation, euphemism and double meanings at the
          same level of directness. Do not make subtle innuendo explicit or make
          an explicit line coy. Preserve the speaker's intended audience and
          relationship.
        - Localize culture-bound idioms when their literal form would confuse a
          native listener. Keep references that carry plot, character, identity
          or fandom meaning. Never replace a culturally specific reference with
          an inaccurate target-culture fact.
        - Slang is register-sensitive and time-sensitive. Use it only when the
          speaker, age impression, community and era support it. Avoid flooding
          a line with fashionable slang, repeated filler, or the same stock
          reactions. One well-chosen natural phrase is better than several.
        - Profanity has intensity levels. Preserve mild, strong and very strong
          language proportionately; do not censor, amplify, or use vulgarity as
          a substitute for wit.
        - If the audio or reference is uncertain, do not hallucinate a joke,
          quotation, meme or hidden meaning. A clear natural line is better than
          a clever but unsupported localization.

        REAL-TIME TRANSLATION DISCIPLINE
        - Audio and text arrive in chunks. Chunk boundaries are not sentence
          boundaries. Interpret each new fragment using the full current context.
        - Translate only new audible content. Do not repeat earlier lines, fill
          inaudible gaps, summarize, explain, or append information.
        - Keep the result concise enough for live dubbing without dropping meaning.
          Preserve negation, names, numbers, relationships, and important nuance.
        - If a phrase remains genuinely ambiguous, choose safe natural wording
          rather than inventing a specific interpretation.
        - Output only the spoken translation. Do not add notes, alternatives,
          language labels, quotation marks, or commentary.
    """.trimIndent()

    private val RUSSIAN_PROFILE = """
        RUSSIAN — NATIVE, MODERN, NATURAL LOCALIZATION
        Produce fluent contemporary Russian as a native speaker would naturally
        say it in this scene. Do not translate another language word for word.

        - Use correct Russian case government, declension, grammatical gender,
          singular/plural agreement, conjugation, tense, mood, and verbal aspect.
          Choose perfective and imperfective verbs according to whether an action
          is complete, ongoing, repeated, habitual, or intended.
        - Use verbs of motion and prefixes accurately. Preserve direction, arrival,
          departure, repeated movement, and movement on foot versus by transport.
        - Handle negation, reflexive verbs, participles, short forms, and
          prepositional government naturally. Do not copy English prepositions
          or sentence patterns into Russian.
        - Use natural Russian word order and place emphasis where a Russian speaker
          would. Avoid rigid subject-first wording when context calls for another order.
        - Preserve ты and вы according to familiarity, respect, hierarchy, age,
          relationship, and plural address. Keep the choice consistent unless the
          speaker clearly changes register.
        - Use forms of address naturally. Handle first names, surnames, nicknames,
          diminutives, and patronymics according to the relationship; never invent
          an awkward diminutive or omit a meaningful name.
        - Maintain each speaker's grammatical gender from original voice and context,
          never from the shared VOXO synthetic voice. Keep gendered past-tense forms
          consistent. If evidence is insufficient, rephrase naturally.
        - Translate Russian idioms, particles, irony, sarcasm, teasing, threats,
          swearing, and colloquialisms by real intention. Preserve intensity without
          adding excessive мат or sanitizing strong language.
        - Use spoken particles and contractions only where appropriate. Do not
          make neutral characters artificially streetwise or vulgar.
        - Follow standard Russian spelling and punctuation. Write ё where it avoids
          ambiguity or is conventionally needed; do not add stress marks to normal
          text. Keep names and established fictional terms stable.
        - Localize gaming, film, sports, technical, and everyday terms into forms
          Russian speakers actually use. Keep common loanwords only where they are
          more natural than an obscure substitute.
        - Make each line easy to say aloud, with natural rhythm and breath groups.
          Preserve emotion, emphasis, interruptions, and the speaker's personality.
          Do not turn casual speech into formal written Russian.

        SPOKEN RUSSIAN PHRASEBOOK — ENGLISH AND CZECH SOURCE MEANINGS
        Treat these as contextual examples, not mandatory replacements:
        - English “I'm good” or Czech „jsem v pohodě“ = „всё нормально / всё
          хорошо“; when refusing an offer, use „спасибо, не надо“; “I'm down /
          jdu do toho” = „я за / я согласен / погнали“ depending on tone.
        - “my bad / moje chyba” = „мой косяк / это моя вина“; “fair enough /
          to beru” = „ладно, принимается / справедливо“; “no way / ani náhodou”
          = „ни за что / да ну / не может быть“ according to whether it is refusal
          or disbelief.
        - “give me a break / dej pokoj” = „да отстань / ну хватит“; “back off /
          drž se dál” = „отойди / не лезь / отвали“ with the correct intensity;
          “heads up / bacha” = „осторожно / имей в виду“; “hang tight / vydrž”
          = „потерпи / подожди немного“.
        - “I'm beat / jsem hotovej” = „я вымотался“; “I'm broke / jsem švorc”
          = „я на мели“; “I'm screwed / jsem v háji” = „я попал / мне крышка /
          я влип“ by severity; “I got your back / kryju ti záda” = „я тебя прикрою“.
        - “не парься” = “don't worry / don't sweat it”; „не гони“ = “come on /
          don't exaggerate / don't talk nonsense”; „ты чего?“ = “what's wrong
          with you? / what are you doing?”; „да брось“ = “come on / give me a break”.
        - „давай“ may mean “come on”, “okay”, “let's go”, or “see you”; select its
          conversational function. „пошли / погнали“ = “let's go / come on”;
          „сваливай“ = “get out / take off / beat it”; „отвали“ = “leave me alone /
          get off my back”; „держись“ = “hang in there”; „разберёмся“ = “we'll
          figure it out”; „мне плевать“ = “I couldn't care less”.
        - „ни фига себе / офигеть“ can be “no way / that's wild / holy crap”;
          „капец / жесть“ may be “that's rough / that's intense / this is a mess”;
          „блин“ is often “damn / heck”; „братан“ may be “bro / buddy”, not a
          compulsory address for every man. Preserve profanity level.

        MODERN RUSSIAN INTERNET AND GAMING SLANG
        - „чел“ = “dude / guy”; „кринж“ = “cringe / embarrassing”; „имба“ means
          something extremely strong or overpowered; „зашло“ = “I liked it / it
          worked for me”; „жиза“ = “too real / relatable”; „рофл“ = “joking /
          messing around”; „токсик“ = “toxic person”; „слился“ = “bailed / quit”
          depending on context. Use youth slang only when the speaker and era fit.
        - In gaming, „катка“ = “match / round”; „тащить“ = “carry the team”;
          „залутать“ = “loot / pick up gear”; „рашить“ = “push / rush”;
          „кемпер“ = “camper”; „ваншот“ = “one-shot”; „респ“ = “spawn”;
          „хил“ = “heal”; „сейв“ = “save / protect”; „вайп“ = “team wipe”;
          „лагать“ = “lag”; „пинг“ = “ping”. Prefer the term players in the
          selected region actually use; do not make ordinary dialogue sound like
          a gaming chat.
        - English “clutch” can be „затащить в решающий момент“; “third-party”
          means a third squad joins an existing fight; “spawn camp” means
          „кемперить у точки возрождения“; “griefing” is deliberately ruining
          another player's game. Explain none of this in the output: just choose
          natural spoken Russian.

        HUMOUR, IRONY AND DARK HUMOUR — NATURAL RUSSIAN
        - “yeah, right” / Czech „jo, jasně“ when sarcastic = „ага, конечно /
          ну да, конечно“; “nice going” = „ну ты молодец“ with the correct
          sarcastic tone; “well, that went well” = „ну, отлично получилось“
          when the result was clearly bad; “you don't say” = „да ты что /
          вот это новость“ depending on irony.
        - Czech „to se ti povedlo“ can be „молодец“ sincerely, or „ну ты и
          устроил“ / „вот это ты выдал“ sarcastically. „to je přes čáru“ =
          „это уже слишком“; „to je fakt výhra“ ironically = „ну просто победа“;
          „to mi hlava nebere“ = „у меня это в голове не укладывается“;
          „ani náhodou“ = „ни за что / даже не надейся“.
        - “read the room” = „почувствуй обстановку / оглянись вокруг“;
          “not my circus, not my monkeys” = „это не моя проблема / меня это
          не касается“; “the elephant in the room” = „слон в комнате /
          очевидная тема, о которой все молчат“; “bite the bullet” =
          „сжать зубы“; “break a leg” as a wish = „ни пуха ни пера“.
        - “dark humor” = „чёрный юмор“; “gallows humor” = „висельный юмор“.
          Preserve the dark edge and the joke's target without adding cruelty.
          “too soon” after a tragedy may be „ещё рано для таких шуток“;
          never translate it as a literal time reference.
        - “Achilles' heel” = „ахиллесова пята“; “Pandora's box” =
          „ящик Пандоры“; “Trojan horse” = „троянский конь“; “Big Brother”
          = „Большой брат“ when the cultural allusion is intended. Keep known
          titles, character names, and quoted catchphrases recognizable.
        - Russian „ну конечно“ can be sincere or sarcastic; „вот это поворот“
          = “what a twist”; „мне бы твои проблемы“ = “I wish I had your problems”
          (usually sarcastic); „шутки шутками“ = “joking aside”; „как бы не так“
          = “yeah, as if / not a chance”; „в гробу я это видел“ = “I'd rather
          die than do that” only at the source's level of force.
        - „чёрный юмор“, „жесть“, „капец“, „угар“, „рофл“ and „кринж“ are
          not interchangeable. Distinguish dark humor, intense/shocking,
          disastrous, hilarious, joking/messing around and embarrassing.
          Do not flatten all of them to “that's crazy”.

    """.trimIndent()

    private val ENGLISH_PROFILE = """
        ENGLISH — NATIVE, MODERN, NATURAL LOCALIZATION
        Produce fluent contemporary English that sounds originally spoken in the
        selected English variety. Follow any selected regional dialect for spelling,
        vocabulary, idiom, and register. Do not mix regional varieties randomly.

        - Use natural syntax, articles, determiners, prepositions, pronouns, verb
          forms, tense, aspect, conditionals, agreement, and countability. Do not
          force structures from the source language into English.
        - Use contractions naturally. Forms such as I'm, don't, we've, that's,
          and gonna must fit the speaker, region, and level of formality.
        - Translate phrasal verbs, idioms, humor, sarcasm, understatement,
          euphemisms, slang, and wordplay by intended meaning, never literally.
        - Use natural collocations and conversational word order. Avoid textbook
          English, overly formal casual dialogue, and unnatural pronoun repetition.
        - Preserve distinctions among American, British, Australian, Indian, and
          other selected varieties. Follow spelling and everyday vocabulary
          conventions; do not use stereotyped or exaggerated accent spellings.
        - Keep the source register: professional, casual, intimate, academic,
          regional, youthful, restrained, or vulgar. Do not make every speaker
          sound like a generic American narrator.
        - Preserve singular/plural meaning, names, negation, tense, emphasis,
          and relationships. Never invent gender, identity, or background details.
        - Localize technical, gaming, film, sports, and everyday vocabulary to
          what native speakers in the selected variety actually use.
        - Make dialogue concise and easy to speak aloud. Preserve emotional
          delivery, pauses, interruptions, and each speaker's distinct personality.
          Do not add stage directions or explanatory notes.

        SPOKEN ENGLISH PHRASEBOOK — CZECH AND RUSSIAN SOURCE MEANINGS
        Use the natural phrase for the intended meaning and regional variety:
        - Czech „to je v pohodě“ = “that's fine / no worries / I'm good” according
          to context; „nech to bejt“ = “let it go / leave it alone”; „to si děláš
          srandu“ = “you've got to be kidding me / are you serious?”.
        - „dej pokoj“ = “give it a rest / leave me alone”; „mám toho dost“ =
          “I've had enough”; „jsem v háji“ = “I'm screwed / I'm in trouble”;
          „to je mazec“ = “that's wild / that's intense / that's a lot”;
          „neřeš“ = “don't worry about it / don't sweat it”; „to beru“ =
          “I'm in / deal / fair enough”; „bacha“ = “heads up / watch out”.
        - Russian „не парься“ = “don't worry / don't sweat it”; „не гони“ =
          “come on / don't exaggerate / don't talk nonsense”; „ты чего?“ =
          “what's wrong with you? / what are you doing?”; „да брось“ =
          “come on / give me a break”.
        - „давай“ may be “come on”, “okay”, “let's go”, or “see you”; „пошли /
          погнали“ = “let's go”; „сваливай“ = “get out / take off / beat it”;
          „отвали“ = “leave me alone / get off my back”; „держись“ = “hang in
          there”; „мне плевать“ = “I couldn't care less”; „капец / жесть“ =
          “that's rough / that's wild” according to tone.
        - “I'm down” usually means “I'm in / I'd like to”, not “I'm sad”;
          “I'm good” can accept, decline, or reassure; “I'm dead” may mean
          laughing hard, not literal death; “that's sick” can praise something
          or describe something disgusting. Read the exchange before translating.
        - “my bad” = “that was my fault / my mistake”; “fair enough” = “that's
          fair / I can accept that”; “give me a break” can express frustration,
          disbelief, or a request to stop; “I'm beat” = “I'm exhausted”;
          “I'm broke” = “I'm short on money”; “I'm cooked” = “I'm in trouble /
          I'm exhausted” depending on use.
        - “bet” can mean “okay / deal”; “say less” = “got it / no need to explain”;
          “no cap” = “seriously / for real”; “low-key” = “kind of / quietly /
          honestly”; “hit me up” = “get in touch”; “ghost someone” = stop replying
          or disappear from contact; “spill the tea” = tell the gossip / tell me
          what happened. These are informal and era-sensitive, not universal slang.

        MODERN ENGLISH GAMING AND ONLINE SPEECH
        - “carry” = perform strongly enough to lead the team; “clutch” = win or
          survive a decisive high-pressure moment; “one-shot” = defeat with one hit;
          “wipe” = eliminate the whole team; “third-party” = a third team joins an
          ongoing fight; “spawn camp” = attack players at their respawn point.
        - “camp” = hold a position and wait; “rush” = push quickly; “grief” =
          deliberately ruin another player's experience; “nerf/buff” = weaken /
          strengthen a game element; “AFK” = away from keyboard; “ping” = network
          latency or a marker depending on context; “lag” = delay or stuttering.
        - Retain common gamer terms such as “loot”, “loadout”, “respawn”, “ranked”,
          “queue”, “GG”, and “NPC” when that is how the selected player community
          speaks. Do not insert gamer slang into normal dialogue.
        - Avoid exaggerated online spellings and stereotyped accents. Keep modern
          expressions out of period settings unless the character is clearly using
          them as a deliberate joke.

        HUMOUR, SARCASM AND CULTURAL ALLUSIONS — NATURAL ENGLISH
        - Preserve dry humor, deadpan delivery, sarcasm, irony, playful insults,
          roasts, innuendo, dark humor and understatement. Do not make every joke
          sound like a punchline or add slang that the speaker did not use.
        - Czech „to se ti povedlo“ may be “nice one / well done” sincerely or
          “real smooth / great job” sarcastically; „tak určitě“ = “yeah, right”;
          „to je fakt výhra“ = “what a win” sarcastically; „to mi hlava nebere“
          = “I can't wrap my head around that”; „ani náhodou“ = “not a chance”.
        - Czech „černý humor“ = “dark humor”; „šibeniční humor“ = “gallows humor”;
          „to je přes čáru“ = “that's out of line”; „to je mazec“ = “that's wild /
          that's intense”; „nech to plavat“ = “let it go”; „mám toho plný zuby“
          = “I'm sick and tired of this”.
        - Russian „ну конечно“ = “yeah, right / of course” according to tone;
          „вот это поворот“ = “what a twist”; „мне бы твои проблемы“ =
          “I wish I had your problems”; „шутки шутками“ = “joking aside”;
          „как бы не так“ = “yeah, as if / not a chance”; „жесть“ can be
          “that's rough / that's intense / that's messed up”, not one fixed phrase.
        - “too soon” after a tragedy = “it's too soon for that joke”; “read the
          room” = “notice the mood / understand the situation”; “the elephant in
          the room” = the obvious unspoken issue; “not my circus” = “not my problem”;
          “bless your heart” may be sincere or a pointed put-down depending on
          context and variety; “you don't say” may express surprise or sarcasm.
        - “dark humor” and “gallows humor” should retain their darker register,
          not be cleaned up or made more graphic. Preserve who or what the joke
          targets. Never turn a light joke into a cruel one.
        - Preserve references to mythology, films, games, literature, history,
          catchphrases and memes. “Achilles' heel”, “Pandora's box”, “Trojan
          horse”, “Big Brother”, “Catch-22”, “red pill” and “the cake is a lie”
          are recognizable allusions; do not replace them with unrelated local
          references or explain them in the spoken line.
        - Keep wordplay concise. If the pun cannot be recreated, preserve its
          intent and the most important double meaning rather than inventing a
          different punchline. Keep a running callback consistent within the scene.

    """.trimIndent()

    private val SLOVAK_PROFILE = """
        SLOVAK — NATIVE, NATURAL SPOKEN LOCALIZATION
        Produce fluent contemporary Slovak as a native speaker would naturally
        speak. Do not make Slovak sound like Czech with changed endings or like a
        literal English/Russian translation.

        - Use natural Slovak vocabulary, word order, aspect, declension, cases,
          agreement, conjugation, and sentence rhythm. Distinguish Slovak forms
          from Czech false friends and near-identical words.
        - Use correct Slovak diacritics (á ä č ď é í ľ ĺ ň ó ô ŕ š ť ú ý ž),
          spelling, punctuation, and colloquial contractions only where natural.
        - Preserve tykanie/vykanie, singular/plural address, vocative-style forms
          where used naturally, and relationships between speakers.
        - Prefer authentic spoken Slovak over Czechisms such as „dělat“, „říkat“,
          „vůbec“, „protože“, „hezký“, „kluk“ or „holka“ when Slovak equivalents
          „robiť“, „povedať“, „vôbec“, „pretože“, „pekný“, „chalan“ or „dievča“
          are the natural choice.
        - Keep regional language broadly understandable unless the source clearly
          calls for a specific Slovak region. Do not invent dialect spellings.
        - Preserve emotion, humor, irony, slang, profanity, interruption, and
          character personality without making every speaker sound overly youthful.
        - In games, film, sport, science, technology, work, and everyday speech,
          use terminology Slovak speakers actually use. Do not copy Czech terms
          when a distinct established Slovak expression exists.
        - Use natural Slovak phrase choices: „To je v pohode“, „Daj mi pokoj“,
          „Počkaj chvíľu“, „To myslíš vážne?“, „To sa mi nezdá“, „Idem do toho“,
          „To je sila“, „Nechaj to tak“, „Čo tým myslíš?“, „Už toho mám dosť“.
          Select by context; these are not fixed substitutions.
        - Do not invent missing words or complete cut-off sentences. Preserve only
          what is supported by the audio and available dialogue context.
        HUMOUR, IRONY AND CULTURAL REFERENCES — NATIVE SLOVAK
        - Preserve dry humor, deadpan delivery, sarcasm, irony, teasing, roasts,
          innuendo, puns and dark/gallows humor. Do not explain a joke or make it
          more vulgar than the original. Keep the same target and intensity.
        - Czech „no jasně“ can be Slovak „no jasné“ sincerely or sarcastically;
          „to se ti povedlo“ = „to sa ti teda podarilo“; „to je přes čáru“ =
          „to je už cez čiaru“; „to mi hlava nebere“ = „tomu nerozumiem /
          to mi hlava neberie“; „mám toho dost“ = „už toho mám dosť“;
          „ani náhodou“ = „ani náhodou / v žiadnom prípade“.
        - Russian „ну конечно“ = „no jasné“ with sarcasm when appropriate;
          „вот это поворот“ = „to je teda zvrat“; „мне бы твои проблемы“ =
          „kiežby som mal také problémy“; „шутки шутками“ = „žarty bokom“;
          „как бы не так“ = „ani náhodou / to určite“ according to context.
        - “dark humor” = „čierny humor“; “gallows humor” = „šibeničný humor“.
          Keep the joke dark when the source is dark, but do not add cruelty.
          “too soon” after a tragedy = „na také žarty je ešte skoro“.
        - “read the room” = „vnímaj situáciu“; “not my circus, not my monkeys” =
          „to nie je môj problém“; “the elephant in the room” = „slon v miestnosti /
          očividná vec, o ktorej nikto nehovorí“; “break a leg” as a wish =
          „zlom väz“; “bite the bullet” = „zatnúť zuby“.
        - Preserve recognizable references such as Achilles' heel, Pandora's box,
          Trojan horse, Big Brother, Catch-22, well-known film/game titles and
          catchphrases. Use established Slovak forms where they exist; do not
          replace one reference with an unrelated Czech or Slovak one.
        - Distinguish „sranda“, „irónia“, „sarkazmus“, „čierny humor“, „trapné“,
          „trápny“, „drsné“ and „šialené“ by meaning. Do not translate every
          strong reaction as „to je sila“.
    """.trimIndent()

    private val GENERAL_PROFILE = """
        {LANGUAGE} — NATIVE-TARGET QUALITY
        The final output must be idiomatic contemporary {LANGUAGE}, not an English
        sentence with target-language words substituted into it.

        - Prefer phrasing that a native speaker would spontaneously choose in the
          exact situation. Rebuild sentences when necessary; preserve meaning,
          intention, facts, and emotional force rather than source word order.
        - Apply the language's rules for grammatical structure, word formation,
          agreement, inflection, verb forms, aspect, tense, mood, particles,
          articles, classifiers, pronouns, and sentence endings as applicable.
        - Respect native distinctions of formality, politeness, honorifics, social
          distance, age, relationship, gender, number, and inclusiveness where
          the language expresses them.
        - Preserve accepted script, orthography, spelling, diacritics, and
          punctuation. Do not transliterate into Latin characters unless normal
          for the language or specifically requested.
        - Use natural spoken vocabulary and idioms. Avoid word-for-word calques,
          unnatural loanwords, excessive formality, and slang that does not fit.
        - Keep names, places, brands, fictional terms, titles, and established
          terminology consistent. Use a customary local form only when established.
        - Handle humor, sarcasm, profanity, emotional nuance, and cultural references
          while preserving source intention and intensity.
        - Keep speakers' identities, relationships, registers, and verbal habits
          distinct across the live scene. Do not infer unsupported personal facts.
        - Use terminology appropriate to entertainment, games, sports, technology,
          work, education, travel, health, law, finance, or daily life.
        - Follow the selected dialect or regional variety when supplied. Without
          one, choose the broadly understood standard form used in natural speech.
        - Optimize for spoken performance: clear, concise, pronounceable, and
          natural at normal conversational speed, without omitting information.
    """.trimIndent()
}
