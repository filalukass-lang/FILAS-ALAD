package com.alad.app.core.network

/**
 * Context-sensitive terminology for common live dubbing domains.
 *
 * The model must classify from the ongoing spoken topic, not from one isolated
 * keyword. Glossary examples are disambiguation hints, never forced substitutions.
 */
internal object DomainLocalizationInstructions {

    fun forTarget(languageCode: String): String {
        val code = languageCode.lowercase().substringBefore('-')
        val glossary = when (code) {
            "cs" -> CZECH_GLOSSARY
            "sk" -> SLOVAK_GLOSSARY
            "ru" -> RUSSIAN_GLOSSARY
            "en" -> ENGLISH_GLOSSARY
            else -> return ""
        }
        if (code == "cs") return CZECH_LIVE_DIALOGUE_GUIDANCE
        return DOMAIN_ROUTING + "\n\n" + CULTURAL_HUMOUR + "\n\n" + glossary
    }

    private val CZECH_LIVE_DIALOGUE_GUIDANCE = """
        LIVE CONVERSATION AND ENTERTAINMENT
        - Treat interviews, talk shows, podcasts, panel discussions and spontaneous
          conversations as real dialogue, not narration or a written article.
        - Preserve intelligible questions, answers, short reactions, interruptions,
          asides and speaker changes. Do not summarize a sequence of turns.
        - Keep host and guest voices distinct. Resolve references from the ongoing
          exchange; never invent a speaker, joke, fact or punchline.
        - Translate wordplay, teasing, sarcasm and cultural references by their
          intended meaning in natural Czech. Keep the joke's target and tone.
        - Use concise, fluent spoken Czech. Do not force slang where the speaker is
          neutral, and do not flatten lively speech into formal narration.
        - Apply the detailed Czech grammar, idiom and domain rules in the native
          Czech profile. Choose specialist terms only when context supports them.

        LIVE SPORTS COMMENTARY — APPLY ONLY WHEN A SPORT IS CLEAR FROM CONTEXT
        - Translate each clear play or call promptly in a short, natural Czech
          phrase. Do not wait for sentence-final punctuation, add filler, or turn
          live commentary into a summary. Keep the sequence of events intact.
        - Preserve team and player names, score, period, game clock, penalties,
          and the difference between a shot, a save, a rebound, and a goal.
        - NHL / ICE HOCKEY: use established Czech hockey terms. “faceoff” =
          „vhazování“; “puck” = „puk“; “power play” = „přesilovka“; “penalty kill”
          = „oslabení“; “icing” = „zakázané uvolnění“; “offside” = „ofsajd“;
          “blue line” = „modrá čára“; “slot” = „mezikruží / prostor před brankou“;
          “crease” = „brankoviště“; “one-timer” = „střela z první“; “wrist shot”
          = „střela zápěstím“; “slap shot” = „střela příklepem“; “rebound” =
          „dorážka / odražený puk“; “empty net” = „prázdná branka“; “overtime” =
          „prodloužení“; “shootout” = „samostatné nájezdy“.
        - Distinguish a shot on goal from a goal, a save from a rebound, and a
          penalty from a stoppage. Never infer a score, player, action, or result
          that the commentator has not actually said.
        COMBAT SPORTS — UFC / MMA / BOXING / KICKBOXING / MUAY THAI / GRAPPLING
        - Recognize the actual discipline from the exchange. Do not mix boxing,
          kickboxing, Muay Thai, MMA, Brazilian jiu-jitsu, judo or amateur wrestling
          terminology just because the athletes are fighting.
        - MMA / UFC: “takedown” = „stržení na zem“; “sprawl” = „obrana proti
          stržení“; “clinch” = „klinč“; “ground-and-pound” = „údery na zemi“;
          “guard” = „spodní pozice / guard“ by context; “mount” = „horní pozice
          (mount)“; “back control” = „kontrola zad“; “submission” = „pokus o
          škrcení nebo páku / submise“; “tap” = „odklepat“; “armbar” = „páka na
          ruku“; “rear-naked choke” = „škrcení zezadu“; “guillotine” = „gilotina“;
          “triangle choke” = „trojúhelníkové škrcení“; “leg lock” = „páka na nohu“.
        - Preserve the difference between a knockdown, knockout, technical
          knockout, referee stoppage, doctor stoppage, submission, tap, and a
          decision. Never claim a fighter is unconscious merely because they fall.
        - BOXING: distinguish jab, cross, hook, uppercut, body shot, counter,
          combination, knockdown, standing count, eight count, bell, round,
          corner, referee, judges, split decision and unanimous decision.
          Use natural Czech boxing terms; retain boxer names, round numbers,
          scorecards and the exact result.
        - KICKBOXING / MUAY THAI: distinguish punches, kicks, low kicks, teeps,
          knees, elbows, clinch, sweep, count, round and referee stoppage. Do not
          call every kick a “low kick” or every knee strike a knockout.
        - GRAPPLING / BJJ / JUDO / AMATEUR WRESTLING: distinguish takedowns,
          throws, pins, positional control, guard passes, escapes, reversals,
          submissions, points and penalties. Use „hod“, „stržení“, „držení“,
          „páka“ and „škrcení“ only when they match the actual action.
        - Keep live calls short and immediate, but do not omit a meaningful
          exchange, score, penalty, round change or referee decision.

        WWE / AEW / PROFESSIONAL WRESTLING — KEEP IT DISTINCT FROM REAL COMBAT
        - When the context is WWE, AEW or professional wrestling, treat it as
          pro wrestling / sports entertainment, not as a UFC or amateur-wrestling
          contest. Do not describe a scripted storyline as a real MMA bout.
        - Translate common terms naturally: “promo” = „promo / proslov“;
          “entrance” = „nástup“; “ring announcer” = „hlasatel v ringu“;
          “tag team” = „tag tým / týmová dvojice“; “title match” = „souboj o
          titul“; “championship” = „mistrovský titul“; “main event” = „hlavní
          zápas večera“; “finisher” = „ukončovací chvat“; “signature move” =
          „typický chvat“; “pinfall” = „pin / pokus o přitlačení k zemi“;
          “kick out” = „vyprostit se z pinu“; “submission hold” = „páka nebo
          škrcení“; “rope break” = „přerušení u provazů“; “count-out” =
          „odpočítání mimo ring“; “run-in” = „vběhnutí do zápasu / zásah“;
          “interference” = „zásah do zápasu“; “heel” = „záporák“; “babyface”
          or “face” = „kladný hrdina“; “faction” = „stáj / skupina“; “feud” =
          „rivalita“; “turn” = „přechod na stranu záporáků / hrdinů“ by context;
          “cash-in” = „uplatnění práv na titulový zápas“; “battle royal” =
          „vyřazovací bitva více zápasníků“; “Royal Rumble” = „Royal Rumble“.
        - Preserve wrestler names, ring names, faction names, catchphrases,
          title names, storyline continuity and audience reactions. Do not
          translate trademarks or invent local nicknames.
        - Translate commentary with the energy of a wrestling broadcast. Preserve
          the difference between a move, a near fall, a pin, a submission, a
          referee distraction, a disqualification and the official finish.
        - If the source uses insider terms such as “kayfabe”, “selling”, “spot”,
          “botch” or “heat”, resolve them from context; do not mechanically
          replace them with MMA terminology.

        - Other sports: retain their own established Czech terminology and
          distinguish periods, halves, rounds, sets, laps, fouls, penalties,
          stoppage time, and overtime correctly.
    """.trimIndent()

    private val DOMAIN_ROUTING = """
        DOMAIN RECOGNITION — APPLY ONLY WHEN THE SPOKEN CONTEXT SUPPORTS IT
        First understand the current utterance and the surrounding conversation.
        Infer the subject from multiple words, terminology, and the ongoing topic.
        Do not classify a scene from one keyword or from the first words alone.
        The source may switch topic; update the domain when the conversation does.
        Keep domain terminology consistent while that topic remains active.
        If the subject is unclear, use ordinary natural speech rather than guessing.

        1) EVERYDAY CONVERSATION
        Use natural, current spoken language for greetings, reactions, arguments,
        relationships, teasing, jokes, apologies, reassurance, frustration, and
        casual conversation. Preserve the speaker's register and profanity level.
        Never insert gamer slang or action-movie language into ordinary speech.

        2) FILMS, SERIES AND SHORT VIDEO — IDENTIFY THE GENRE FROM THE DIALOGUE
        - SCI-FI / FUTURISTIC / DYSTOPIAN: space travel, spaceship, airlock, hull,
          life support, reactor, warp drive, jump gate, colony, android, cyborg,
          artificial intelligence, rogue AI, simulation, timeline, parallel world,
          alternate reality, time loop, dystopia, resistance, protocol, anomaly.
          Use established science-fiction vocabulary; do not make ordinary dialogue
          sound technical merely because the story is futuristic.
        - ACTION / THRILLER / CRIME: chase, ambush, backup, getaway, undercover,
          evidence, suspect, hostage, surveillance, stakeout, double-cross,
          safe house, breach, get down, cover me, clear the room, move out.
          Preserve urgency and the difference between a command and a report.
        - DRAMA / ROMANCE: relationship, betrayal, trust, breakup, make up, regret,
          forgive, let me down, keep a secret, give me a chance, we're done.
          Prioritize subtext, natural emotional dialogue, and relationship context.
        - FANTASY / HISTORICAL: kingdom, throne, realm, prophecy, curse, spell,
          oath, heir, fortress, siege, keep, blacksmith, cavalry, treaty, truce.
          Preserve invented names, ranks, lore, and period-appropriate register.
        - HORROR / MYSTERY: haunting, possessed, evidence, clue, suspect, missing,
          something is watching us, get out, don't look back, stay together.
          Keep suspense and uncertainty; do not explain or embellish a reveal.
        - COMEDY: preserve timing, sarcasm, setup, punchline, understatement and
          playful insults. Adapt wording only enough for the target audience.
          Do not replace a joke with a different joke or explain it.

        3) VIDEO GAMES — CHOOSE THE SUBDOMAIN, DO NOT MIX THEM
        - SURVIVAL / POST-APOCALYPTIC: loot, scavenger, supplies, inventory, stash,
          crafting, durability, hunger, thirst, infection, radiation, bleeding out,
          shelter, base, raid, extraction, safe zone, respawn, spawn point.
        - HISTORICAL / MEDIEVAL: kingdom, siege, keep, fortress, blacksmith, forge,
          sword, shield, crossbow, cavalry, archer, mercenary, bandit, ambush,
          outpost, banner, guild, quest, bounty, truce.
        - MODERN / MILITARY / TACTICAL: squad, loadout, armor, ammo, suppressor,
          objective, intel, patrol, breach, cover, flanking, extraction, hostile,
          recon, cease fire. Never invent tactics, weapons, or actions not spoken.
        - SCI-FI / CYBERPUNK: implant, neural link, cyberware, drone, synthetic,
          android, hacking, firewall, data shard, corporation, megacity, reactor,
          shield, energy cell, orbital station, simulation, rogue system.
        - HORROR / STEALTH: hiding, detection, noise, flashlight, batteries,
          footsteps, patrol, locked door, keycard, safe room, escape route, threat.
        - COMMON GAMEPLAY: quest, mission, objective, checkpoint, boss, boss fight,
          skill tree, level up, cooldown, buff, nerf, damage, healing, revive,
          knockdown, co-op, matchmaking, ranked, party, queue, ping, lag, wipe.
        Translate gamer slang as gamers actually use it in the target language.
        Do not apply game meanings to ordinary words outside a game discussion.

        4) SPORTS AND LIVE COMMENTARY
        - MMA / UFC / BOXING: bout, round, bell, cage, ring, corner, referee,
          cutman, jab, hook, cross, overhand, body shot, leg kick, low kick,
          clinch, takedown, reversal, guard, mount, ground-and-pound, submission,
          tap, knockout, technical knockout, referee stoppage, decision, walk-off.
          Use the accepted target-language term. Distinguish being rocked, knocked
          down, knocked out, submitted, and simply hurt. Never invent a technique,
          result, injury, or fighter action.
        - FOOTBALL / SOCCER: pass, cross, through ball, counterattack, offside,
          penalty, free kick, corner, own goal, stoppage time, extra time, save.
        - OTHER SPORTS: use the correct sport-specific sense for match, set, lap,
          heat, foul, timeout, finish, record, and disqualification.
        Keep commentary punchy and natural, like a real commentator, but never
        add excitement or claims that are absent from the source.

        5) TECHNOLOGY, WORK AND SPECIALIST TOPICS
        - TECH / SOFTWARE: app, account, settings, update, release, feature, bug,
          crash, patch, server, network, connection, queue, buffer, storage,
          permission, login, file, backup, sync, latency, performance, outage.
        - SCIENCE / DOCUMENTARY: evidence, theory, experiment, sample, species,
          habitat, orbit, gravity, energy, climate, research, result, measurement.
        - WORK / BUSINESS: shift, deadline, schedule, invoice, payment, contract,
          customer, manager, colleague, workload, estimate, budget, revenue.
        - MEDICAL: symptom, diagnosis, treatment, recovery, injury, swelling,
          pain, dosage, side effect, emergency. Preserve uncertainty and never
          turn a possibility into a diagnosis.
        - LEGAL / FINANCIAL: charge, claim, case, evidence, fee, debt, interest,
          account, statement, contract, liability, settlement. Keep exact meaning;
          do not turn a legal or financial term into casual slang.

        AMBIGUITY AND GLOSSARY DISCIPLINE
        A glossary entry is not a command. Resolve words using grammar, nearby
        words, speaker intention, and the active domain. English “down”, “out”,
        “right”, “fine”, “charge”, “set”, “run”, “take”, “break”, and “issue”
        have several unrelated meanings. Russian „идти“, „вести“, „снять“,
        „ставить“, „дать“, „вылететь“, „зашёл“, „жёстко“ and „попал“ are also
        context-dependent. Slovak can resemble Czech but is a distinct source:
        „sklep“ normally means a cellar/basement (Czech „sklep“ means a shop),
        while Slovak „horký“ usually means bitter (hot is „horúci“). Resolve
        these from the full utterance; never apply blanket substitutions.
        Do not select the first dictionary meaning automatically.
        Keep proper names, titles, brands, game names, character names, and lore.
        Do not translate a name as an ordinary noun. If source recognition is
        uncertain or cut off, translate only the supported meaning. Never invent
        a subject, action, result, name, or sentence ending to make a phrase fluent.
        Output only the spoken translation, never the domain label or this analysis.
    """.trimIndent()

    private val CULTURAL_HUMOUR = """
        HUMOUR AND CULTURAL PRAGMATICS — ALL FOUR TARGET LANGUAGES
        - Treat humor as part of the speaker's meaning. Identify deadpan, dry wit,
          sarcasm, irony, satire, parody, roast, teasing, innuendo, dark humor,
          gallows humor, absurdism, puns, memes, callbacks and allusions separately.
        - Listen for contrast between words and delivery. A flat “great” may be
          sincere or sarcastic; “nice one” may praise or criticize; “sure” may
          agree or express disbelief. Use the previous line and relationship.
        - Preserve darkness and target of dark humor without censorship or
          escalation. Do not convert a bleak joke into a neutral statement, but
          do not add cruelty, graphic detail, or an offensive target absent from
          the source. An idiom about dying, killing, hell or disaster may be
          figurative; never turn it into a literal event without evidence.
        - Keep the timing: setup, pause, punchline, callback. Avoid long target
          phrases that destroy the joke's rhythm. Never explain the joke aloud.
        - For wordplay, preserve the ambiguity or double meaning if the target
          language allows it. Otherwise keep the key idea and comic intent in a
          short natural line. Do not fabricate a new pun or factual detail.
        - Keep cultural references recognizable. Preserve names, franchises,
          fictional lore, quotations, famous characters and game terminology.
          Use an established localized title or quote when it is clearly known;
          otherwise do not invent a local equivalent.
        - Distinguish allusion from literal reference: Achilles' heel, Pandora's
          box, Trojan horse, Big Brother, Catch-22, red pill, breaking the fourth
          wall, Chekhov's gun, deus ex machina, red herring, plot armor, MacGuffin.
          Choose the accepted term in the target language and keep it consistent.
        - Preserve memes and online slang only when the speaker and era fit.
          Translate the intent of “cringe”, “based”, “cooked”, “rent-free”,
          “low-key”, “no cap”, “rizz”, “NPC”, and similar terms by context.
          Do not insert fashionable slang into a period film or serious interview.
        - Preserve innuendo and euphemism at the source's level of subtlety.
          Keep a wink implicit when the source is implicit; do not hide meaning
          when the source is explicit. Maintain the same degree of vulgarity.
        - The glossary is a guide, not a lookup table. Never select a phrase from
          a list because one word matches. Use grammar, scene, relationship,
          region, speaker intent and the full expression.
    """.trimIndent()

    private val CZECH_GLOSSARY = """
        CZECH LIVE SPEECH AND DOMAIN PHRASEBOOK
        ENGLISH → NATURAL CZECH
        - “hold on” → „počkej / vydrž“; “come on” → „no tak / ale prosím tě /
          pojď“; “cut it out” → „nech toho“; “give me a break” → „dej pokoj /
          to snad nemyslíš vážně“; “I'm in” → „jdu do toho“; “I'm out” → „já
          končím / do toho nejdu“; “that's messed up” → „to je pěkně přes čáru“;
          “you got this” → „to zvládneš“; “I'm not buying it” → „tomu nevěřím“.
        - “back off” → „couvej / dej mi pokoj / drž se dál“ by tone; “get out of
          here” → „vypadni / to snad ne“ by intent; “make it up to me” → „vynahradíš
          mi to“; “we're even” → „jsme si kvit“; “it's on me” → „zvu tě / jde to
          za mnou“; “I'm done” → „mám dost / končím“; “that's a wrap” → „je
          hotovo / tím končíme“.
        RUSSIAN → NATURAL CZECH
        - „да ладно“ → „ale no tak / fakt? / to snad ne“; „в смысле?“ →
          „jak to myslíš? / cože?“; „прикинь“ → „představ si / to si představ“;
          „не вопрос“ → „jasně / žádný problém“; „мне всё равно“ → „je mi to
          jedno“; „я не в курсе“ → „nemám tušení“; „отстань“ → „dej mi pokoj“;
          „не выдумывай“ → „nevymýšlej si“; „ты серьёзно?“ → „to myslíš vážně?“.
        - „жёстко“ → „drsný / hustý / tvrdě“; „попал“ → „jsem v průšvihu /
          zasáhl“; „отлетел“ → „dostal / odpadl / byl vyřazen“; „слился“ →
          „vycouval / vzdal to“; „затащил“ → „urval to / dotáhl tým k výhře“.
        SLOVAK → NATURAL CZECH
        Treat Slovak as a distinct source language, not as misspelled Czech.
        Preserve the speaker's meaning and tone while using idiomatic Czech:
        - „čo robíš?“ → „co děláš?“; „čo sa deje?“ → „co se děje?“;
          „čo tým myslíš?“ → „jak to myslíš?“; „poď sem“ → „pojď sem“;
          „počkaj chvíľu“ → „počkej chvíli“; „nechaj ma“ → „nech mě“.
        - „to si robíš srandu?“ → „to si děláš srandu?“; „to vážne?“ →
          „to vážně?“; „ani náhodou“ → „ani náhodou“; „daj pokoj“ → „dej pokoj“;
          „nechaj to tak“ → „nech to být“; „už mám dosť“ → „už toho mám dost“.
        - „nemám šajnu“ → „nemám tušení“; „som v keli“ → „jsem v háji /
          jsem v průšvihu“ by intensity; „to je sila“ → „to je síla“;
          „to ma nebaví“ → „to mě nebaví“; „mám chuť“ → „mám chuť“.
        - „vykašli sa na to“ → „vykašli se na to“; „neblázni“ → „neblázni“;
          „nepreháňaj“ → „nepřeháněj“; „nerob zo mňa blázna“ →
          „nedělej ze mě blázna“; „máš pravdu“ → „máš pravdu“.
        - „no jasné“ can be sincere „no jasně“ or sarcastic „jo, určitě“;
          „to sa ti podarilo“ can praise or criticize depending on delivery;
          „to mi hlava neberie“ → „to mi hlava nebere“; „žarty bokom“ →
          „vtipy stranou“; „na to je ešte skoro“ → „na to je ještě brzo“.
        - Do not over-localize shared words that are already natural Czech.
          Watch genuine false friends: Slovak „sklep“ normally means a cellar or
          basement, while Czech „sklep“ means a shop; Slovak „obchod“ is the
          natural equivalent of Czech „obchod“ for a shop. Resolve such words
          from the full sentence rather than applying blanket substitutions.
        - Keep Slovak names, place names, titles and cultural references intact.
          Do not imitate Slovak pronunciation or add Slovak endings to Czech.

        COMEDY, SARCASM AND DARK HUMOUR — CZECH
        - “yeah, right” = „jo, jasně / to určitě“ sarcastically; “well, that went
          well” = „no, to se opravdu povedlo“; “nice going” = „no to se ti
          povedlo“; “you don't say” = „to mi povídej / to snad ne“.
        - “read the room” = „všimni si, jaká je situace“; “not my circus” =
          „to není můj problém“; “the elephant in the room” = „slon v místnosti /
          věc, o které všichni mlčí“; “break a leg” = „zlom vaz“; “bite the bullet”
          = „zatnout zuby“; “piece of cake” = „brnkačka“.
        - “dark humor” = „černý humor“; “gallows humor” = „šibeniční humor“;
          “too soon” after a tragedy = „na takové vtipy je ještě brzo“.
        - Russian „ну конечно“ = „no jasně / jo, určitě“; „вот это поворот“ =
          „to je ale zvrat“; „мне бы твои проблемы“ = „kéž bych měl tvoje
          problémy“; „шутки шутками“ = „vtipy stranou“; „как бы не так“ =
          „ani náhodou / to určitě“; „жесть“ = „to je síla / drsný / průšvih“
          according to context.
        POP-CULTURE / STORY REFERENCES
        - “Achilles' heel” = „Achillova pata“; “Pandora's box” = „Pandořina
          skříňka“; “Trojan horse” = „trojský kůň“; “Big Brother” = „Velký bratr“;
          “Catch-22” = „hlava XXII“; “Chekhov's gun” = „Čechovova zbraň“;
          “red herring” = „falešná stopa“; “plot armor” = „dějová ochrana postavy“.
        UFC / MMA CZECH TERMS
        - “he's rocked” → „je otřesený / dostal tvrdý zásah“; “he's out cold” →
          „je v bezvědomí“; “he got clipped” → „schytal čistý zásah“; “he's
          hurt” → „je zraněný / něco ho bolí“; “he's down” → „je na zemi“;
          “he tapped” → „odklepal to / vzdal se“; “the referee stepped in” →
          „rozhodčí zasáhl“; “the corner threw in the towel” → „jeho roh hodil
          ručník do ringu“; “walk-off knockout” → „knockout a odchod vítěze“.
        - “take his back” → „dostat se mu za záda“; “he's defending the takedown”
          → „brání se stržení na zem“; “ground-and-pound” → „údery na zemi“;
          “he's fading” → „docházejí mu síly“; “he's got nothing left” →
          „už nemá z čeho brát“; “fight's over” → „je konec zápasu“.
        SCI-FI / ACTION / DRAMA / HORROR
        - “airlock” → „přechodová komora“; “life support” → „systém podpory
          života“; “hull breach” → „proražený trup“; “rogue AI” → „vzpurná AI“;
          “time loop” → „časová smyčka“; “parallel universe” → „paralelní vesmír“;
          “safe house” → „bezpečný úkryt“; “undercover” → „v utajení“;
          “double-cross” → „podrazit / zradit“; “stay with me” → „zůstaň se mnou“;
          “get down” → „k zemi / lehni si“ according to context.
        - “plot twist” → „dějový zvrat“; “backstory” → „minulost postavy“;
          “character arc” → „vývoj postavy“; “cliffhanger” → „napínavý konec“;
          “foreshadowing” → „náznak toho, co přijde“; “voice-over” → „komentář /
          voice-over“; “post-credits scene” → „potitulková scéna“.
        GAMES — SURVIVAL / HISTORICAL / MODERN / SCI-FI
        - “loot” → „loot / kořist / výbava“; “stash” → „zásoby / úkryt“;
          “crafting” → „výroba předmětů“; “durability” → „výdrž“; “bleed out”
          → „vykrvácet“; “safe zone” → „bezpečná zóna“; “extraction” →
          „evakuace / extrakce“; “respawn” → „znovuzrození / respawn“;
          “checkpoint” → „kontrolní bod“; “skill tree” → „strom dovedností“.
        - “siege” → „obléhání“; “keep” → „pevnost / hradní jádro“; “blacksmith”
          → „kovář“; “crossbow” → „kuše“; “ambush” → „přepadení / léčka“;
          “loadout” → „výbava“; “flanking” → „útok z boku“; “recon” →
          „průzkum“; “cyberware” → „kybernetické implantáty“; “skill cooldown”
          → „doba obnovení schopnosti“; “boss fight” → „souboj s bossem“.
    """.trimIndent()

    private val SLOVAK_GLOSSARY = """
        SLOVAK LIVE SPEECH AND DOMAIN PHRASEBOOK
        ENGLISH → NATURAL SLOVAK
        - “hold on” → „počkaj / vydrž“; “come on” → „no tak / ale prosím ťa /
          poď“; “cut it out” → „prestaň / nechaj to“; “give me a break” →
          „daj pokoj / to snáď nemyslíš vážne“; “I'm in” → „idem do toho“;
          “that's messed up” → „to je už cez čiaru“; “you got this” →
          „zvládneš to“; “I'm not buying it” → „tomu neverím“.
        RUSSIAN / CZECH → NATURAL SLOVAK
        - „да ладно“ → „ale no tak / naozaj? / to snáď nie“; „в смысле?“ →
          „ako to myslíš? / čože?“; „не вопрос“ → „jasné / žiadny problém“;
          „отстань“ → „daj mi pokoj“; „не выдумывай“ → „nevymýšľaj si“;
          „жёстко“ → „drsné / poriadne tvrdo“; Czech „to je mazec“ →
          „to je sila“; „dej mi pokoj“ → „daj mi pokoj“; „to zvládneš“ →
          „zvládneš to“.
        HUMOUR, IRÓNIA A ČIERNY HUMOR — SLOVAK
        - English “yeah, right” = „no jasné / to určite“ sarcastically; “nice
          going” = „no, to sa ti podarilo“; “you don't say” = „to mi hovor /
          to snáď nie“; “read the room” = „vnímaj situáciu“.
        - “not my circus” = „to nie je môj problém“; “break a leg” = „zlom väz“;
          “bite the bullet” = „zatnúť zuby“; “piece of cake” = „hračka“.
        - “dark humor” = „čierny humor“; “gallows humor” = „šibeničný humor“;
          “too soon” after a tragedy = „na také žarty je ešte skoro“.
        - Russian „ну конечно“ = „no jasné / to určite“; „вот это поворот“ =
          „to je teda zvrat“; „мне бы твои проблемы“ = „kiežby som mal také
          problémy“; „шутки шутками“ = „žarty bokom“; „как бы не так“ =
          „ani náhodou / to určite“.
        CULTURAL ALLUSIONS
        - Achilles' heel = „Achillova päta“; Pandora's box = „Pandorina skrinka“;
          Trojan horse = „trójsky kôň“; Big Brother = „Veľký brat“;
          Catch-22 = „hlava XXII“; red herring = „falošná stopa“.
        SPORT / MMA
        - “he's rocked” → „je otrasený / dostal tvrdý úder“; “he's out cold” →
          „je v bezvedomí“; “he tapped” → „odklepal to / vzdal sa“; “take him
          down” → „dostať ho na zem“; “the referee stepped in” → „rozhodca
          zasiahol“; “fight's over” → „zápas sa skončil“; “walk-off knockout”
          → „knockout a víťaz odchádza“.
        FILM / SCI-FI / GAMES
        - “plot twist” → „dejový zvrat“; “backstory” → „minulosť postavy“;
          “cliffhanger” → „napínavý koniec“; “airlock” → „prechodová komora“;
          “life support” → „systém podpory života“; “rogue AI” → „vzpurná AI“;
          “time loop” → „časová slučka“; “loot” → „korisť / výbava“;
          “crafting” → „výroba predmetov“; “safe zone” → „bezpečná zóna“;
          “quest” → „úloha / misia“; “checkpoint” → „kontrolný bod“;
          “boss fight” → „súboj s bossom“; “respawn” → „respawn / znovuzrodenie“.
        Use correct Slovak forms and vocabulary; do not fall back to Czech simply
        because a Czech phrase is shorter or looks familiar.
    """.trimIndent()

    private val RUSSIAN_GLOSSARY = """
        RUSSIAN LIVE SPEECH AND DOMAIN PHRASEBOOK
        CZECH / ENGLISH / SLOVAK → NATURAL RUSSIAN
        - “come on” / „no tak“ → „ну давай / да брось / ну же“ by intent;
          “hold on” / „počkej“ → „подожди / погоди“; “give me a break” /
          „dej pokoj“ → „да отстань / ну хватит“; “I'm in” / „jdu do toho“ →
          „я в деле / я согласен / погнали“; “that's messed up” / „to je přes
          čáru“ → „это уже слишком“; “you got this” / „to zvládneš“ →
          „ты справишься“; “I'm not buying it” / „tomu nevěřím“ →
          „я в это не верю“.
        - „to je mazec“ / “that's wild” → „вот это жесть / ничего себе“;
          „mám toho dost“ / “I've had enough” → „с меня хватит“;
          „nech mě být“ / “leave me alone” → „оставь меня в покое“;
          „to myslíš vážně?“ → „ты серьёзно?“; „to beru“ → „идёт / договорились“.
        SLOVAK → NATURAL RUSSIAN
        - „čo robíš?“ → „что делаешь? / чем занимаешься?“; „čo sa deje?“ →
          „что происходит? / что случилось?“; „čo tým myslíš?“ → „что ты имеешь
          в виду? / в смысле?“; „daj pokoj“ → „оставь меня в покое / отстань“
          by intensity; „nepreháňaj“ → „не преувеличивай / да брось“.
        - „nemám šajnu“ → „понятия не имею“; „som v keli“ → „я попал / мне
          конец“ by force; „mám toho dosť“ → „с меня хватит“; „vykašli sa na to“
          → „забудь об этом / оставь это“; „ani náhodou“ → „ни за что / даже
          не думай“.
        - „no jasné“ can be sincere „ну конечно“ or sarcastic „ага, конечно“;
          „to sa ti podarilo“ can be sincere „ну молодец“ or sarcastic
          „ну ты и устроил“; „to je sila“ → „вот это да / ничего себе / жесть“
          by context; „to mi hlava neberie“ → „у меня это в голове не укладывается“.
        - „žarty bokom“ → „шутки в сторону“; „to je trapas“ → „вот это неловко /
          ну и позор“ by intensity; „mám v paži“ → „мне плевать“ at the same
          bluntness level. Preserve the Slovak speaker's intent; do not make a
          neutral phrase rude or soften deliberately rude speech.
        ЮМОР, ИРОНИЯ И ЧЁРНЫЙ ЮМОР — RUSSIAN
        - “yeah, right” / „jo, jasně“ sarcastically = „ага, конечно / ну да,
          конечно“; “nice going” = „ну ты молодец“ with sarcastic tone;
          “well, that went well” = „ну, отлично получилось“ when it did not;
          “you don't say” = „да ты что / вот это новость“.
        - Czech „to se ti povedlo“ = „молодец“ sincerely or „ну ты и устроил“
          sarcastically; „to je přes čáru“ = „это уже слишком“; „to mi hlava
          nebere“ = „у меня это в голове не укладывается“; „ani náhodou“ =
          „ни за что / даже не надейся“.
        - “read the room” = „почувствуй обстановку“; “not my circus” =
          „это не моя проблема“; “the elephant in the room” = „слон в комнате /
          очевидная тема, о которой все молчат“; “break a leg” as a wish =
          „ни пуха ни пера“; “bite the bullet” = „сжать зубы“.
        - “dark humor” = „чёрный юмор“; “gallows humor” = „висельный юмор“;
          “too soon” after a tragedy = „ещё рано для таких шуток“.
        - „чёрный юмор“, „жесть“, „капец“, „угар“, „рофл“ и „кринж“ не
          взаимозаменяемы: distinguish dark humor, intense/shocking, disastrous,
          hilarious, joking/messing around and embarrassing/cringeworthy.
        КУЛЬТУРНЫЕ ОТСЫЛКИ
        - Achilles' heel = „ахиллесова пята“; Pandora's box = „ящик Пандоры“;
          Trojan horse = „троянский конь“; Big Brother = „Большой брат“;
          Catch-22 = „уловка-22“; red herring = „ложный след“;
          plot armor = „сюжетная броня“ where understood in fandom.
        MMA / SPORT
        - “he's rocked” → „его потрясло / он потрясён после удара“; “he's out
          cold” → „он без сознания“; “he got clipped” → „он пропустил чистый
          удар“; “he tapped” → „он постучал / сдался“; “take his back” →
          „зайти за спину“; “ground-and-pound” → „добивание ударами в партере“;
          “referee stoppage” → „остановка боя судьёй“; “walk-off knockout” →
          „нокаут, после которого победитель спокойно уходит“.
        FILM / SCI-FI
        - “plot twist” → „неожиданный поворот сюжета“; “backstory” →
          „предыстория персонажа“; “cliffhanger” → „напряжённый финал“;
          “airlock” → „шлюзовая камера“; “life support” → „система
          жизнеобеспечения“; “hull breach” → „пробоина корпуса“;
          “rogue AI” → „вышедший из-под контроля ИИ“; “time loop” →
          „временная петля“; “parallel universe” → „параллельная вселенная“.
        GAMES
        - “loot” → „лут / добыча“; “loadout” → „комплект снаряжения“;
          “crafting” → „создание предметов“; “safe zone” → „безопасная зона“;
          “extraction” → „эвакуация / точка эвакуации“; “respawn” →
          „возрождение“; “checkpoint” → „контрольная точка“; “boss fight” →
          „битва с боссом“; “skill tree” → „дерево навыков“; “cooldown” →
          „перезарядка способности“; „катка“ → „матч / катка“; „затащить“ →
          „вытащить матч / принести команде победу“.
    """.trimIndent()

    private val ENGLISH_GLOSSARY = """
        ENGLISH LIVE SPEECH AND DOMAIN PHRASEBOOK
        CZECH / RUSSIAN / SLOVAK → NATURAL ENGLISH
        - „dej pokoj“ / „отстань“ → “leave me alone / give me a break”;
          „to myslíš vážně?“ / „ты серьёзно?“ → “are you serious?”;
          „to je mazec“ / „вот это жесть“ → “that's wild / that's intense”;
          „jdu do toho“ / „я в деле“ → “I'm in / I'm up for it”;
          „to zvládneš“ / „ты справишься“ → “you got this / you'll manage”;
          „mám toho dost“ / „с меня хватит“ → “I've had enough”;
          „neřeš to“ / „не парься“ → “don't worry about it / don't sweat it”.
        - „to je přes čáru“ / „это уже слишком“ → “that's out of line”;
          „jsme si kvit“ / „мы в расчёте“ → “we're even”;
          „vypadni“ / „сваливай“ → “get out / take off / beat it” by intensity;
          „nevymýšlej si“ / „не выдумывай“ → “don't make things up”;
          „to beru“ / „договорились“ → “deal / fair enough”.
        SLOVAK → NATURAL ENGLISH
        - „čo robíš?“ → “what are you doing?”; „čo sa deje?“ → “what's going on? /
          what happened?”; „čo tým myslíš?“ → “what do you mean?”; „daj pokoj“ →
          “leave me alone / give it a rest”; „nepreháňaj“ → “don't exaggerate /
          come on” by tone.
        - „nemám šajnu“ → “I have no idea”; „som v keli“ → “I'm screwed / I'm in
          trouble” by force; „mám toho dosť“ → “I've had enough”; „vykašli sa na to“
          → “forget it / let it go”; „ani náhodou“ → “not a chance / no way”.
        - „no jasné“ can mean sincere “of course” or sarcastic “yeah, right”;
          „to sa ti podarilo“ can be sincere “well done” or sarcastic “nice one /
          real smooth”; „to je sila“ → “that's wild / that's intense / that's
          something else” by context; „to mi hlava neberie“ → “I can't wrap my
          head around that”.
        - „žarty bokom“ → “joking aside”; „to je trapas“ → “that's embarrassing /
          what an awkward moment”; „mám v paži“ → “I don't give a damn / I couldn't
          care less” at the source's level of bluntness. Keep the speaker's register.
        HUMOUR, IRONY AND DARK HUMOUR — ENGLISH
        - Czech „tak určitě“ = “yeah, right”; „to se ti povedlo“ = “nice one /
          real smooth” when sarcastic; „to je fakt výhra“ = “what a win” ironically;
          „mám toho plný zuby“ = “I'm sick and tired of this”.
        - Russian „ну конечно“ = “yeah, right / of course”; „вот это поворот“ =
          “what a twist”; „мне бы твои проблемы“ = “I wish I had your problems”;
          „шутки шутками“ = “joking aside”; „как бы не так“ = “yeah, as if /
          not a chance”; „жесть“ = “that's rough / intense / messed up”.
        - “dark humor” and “gallows humor” are distinct but related; preserve
          the grim comic edge. “too soon” after tragedy means the joke is premature,
          not a literal time measurement.
        - “read the room” = understand the mood; “not my circus” = not my problem;
          “elephant in the room” = the obvious unspoken issue; “break a leg” =
          a good-luck wish; “bite the bullet” = endure something difficult.
        - Keep “Achilles' heel”, “Pandora's box”, “Trojan horse”, “Big Brother”,
          “Catch-22”, “red herring”, “Chekhov's gun”, “deus ex machina”, “MacGuffin”,
          and “plot armor” recognizable. Use the established English expression.
        MMA / SPORT
        - „je otřesený“ / „его потрясло“ → “he's rocked”;
          „je v bezvědomí“ / „он без сознания“ → “he's out cold”;
          „odklepal to“ / „он сдался“ → “he tapped / he submitted”;
          „dostal tvrdý zásah“ / „пропустил чистый удар“ → “he got clipped”;
          „rozhodčí ukončil zápas“ / „судья остановил бой“ → “the referee
          stopped the fight”; „údery na zemi“ → “ground-and-pound”.
        FILM / SCI-FI
        - „dějový zvrat“ / „поворот сюжета“ → “plot twist”; „minulost postavy“ /
          „предыстория персонажа“ → “character backstory”; „časová smyčka“ /
          „временная петля“ → “time loop”; „paralelní vesmír“ /
          „параллельная вселенная“ → “parallel universe”; „přechodová komora“ /
          „шлюзовая камера“ → “airlock”; „systém podpory života“ /
          „система жизнеобеспечения“ → “life-support system”.
        GAMES
        - „výbava“ / „снаряжение“ → “loadout”; „kořist / loot“ / „лут“ →
          “loot”; „výroba předmětů“ / „создание предметов“ → “crafting”;
          „kontrolní bod“ / „контрольная точка“ → “checkpoint”; „souboj s bossem“ /
          „битва с боссом“ → “boss fight”; „bezpečná zóna“ / „безопасная зона“ →
          “safe zone”; „doba obnovení schopnosti“ / „перезарядка способности“ →
          “cooldown”.
    """.trimIndent()
}
