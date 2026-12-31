// Auto-ported verbatim from uk_words.js (UK-Tube v1.5 Premium).

#[derive(Debug, Clone, Copy)]
pub struct CategoryDef {
    pub id: &'static str,
    pub name: &'static str,
    pub ex: &'static str,
    pub words: &'static [&'static str],
    pub extends_fun: bool,
}

pub const UK_FUN: &[&str] = &[
    "letra", "traduccion", "traducción", "432hz", "528hz", "8d",
    "calm down", "rema", "sub español", "arishfa", "arishfa khan", "makeup",
    "make up", "grwm", "get ready with me", "skincare", "ashu bhandari", "technical guruji",
    "tech burner", "techburner", "technology gyan", "trakin tech", "geekyranjit", "mrwhosetheboss",
    "mkbhd", "unbox therapy", "unboxing", "tech review", "phone review", "camera test",
    "counting unit", "tmkoc", "taarak mehta", "tarak mehta", "jethalal", "motu patlu",
    "sonic", "gang", "shiva cartoon", "chhota bheem", "doraemon", "shinchan",
    "oggy", "pokemon", "cartoon", "gattu battu", "jujutsukaisen", "phonk",
    "slowed", "reverb", "spedup", "sukuna", "gojo", "funk",
    "brazilianphonk", "slowedreverb", "nightcore", "8daudio", "bassboosted", "playlist",
    "status", "whatsappstatus", "attitude", "sigma", "gigachad", "anime",
    "episode", "ep.", "ep", "season", "dubbed", "hindi dubbed",
    "english sub", "eng sub", "subbed", "dub", "watch online", "full movie",
    "movie", "web series", "trailer", "teaser", "official video", "music video",
    "song", "songs", "lyrics", "lyrical", "jukebox", "remix",
    "lofi", "amv", "edit", "edits", "meme", "memes",
    "funny", "comedy", "prank", "roast", "reaction", "reacts",
    "vlog", "vlogs", "shorts", "#shorts", "reels", "gameplay",
    "walkthrough", "let's play", "lets play", "speedrun", "minecraft", "gta",
    "free fire", "freefire", "bgmi", "pubg", "valorant", "fortnite",
    "roblox", "call of duty", "cod", "clash of clans", "clash royale", "among us",
    "genshin", "highlights", "ipl", "cricket live", "live match", "bigg boss",
    "kapil sharma", "standup", "stand-up", "podcast", "naruto", "one piece",
    "demon slayer", "jujutsu", "attack on titan", "dragon ball", "bleach", "solo leveling",
    "my hero academia", "chainsaw man", "spy x family", "death note", "tokyo revengers", "haikyuu",
    "blue lock", "boruto", "pokemon", "doraemon", "shinchan", "netflix",
    "prime video", "hotstar", "crunchyroll", "manga", "manhwa", "webtoon",
    "k-drama", "kdrama", "drama", "unboxing", "tech review", "mukbang",
    "asmr", "challenge", "satisfying", "compilation", "top 10", "facts you didn't know",
    "mrbeast", "carryminati", "triggered insaan", "s01", "s02", "1080p",
    "720p", "x264", "x265", "hevc", "webrip", "bluray",
    "web-dl", ".mkv", "montagem", "funk mix", "phonk mix", "gym phonk",
    "drift phonk", "car music", "sped up", "slowed down", "slowed + reverb", "looped",
    "1 hour", "10 hours", "best part", "edit audio", "audio edit", "tiktok",
    "tik tok", "tiktok remix", "trending", "viral", "bgm", "ost",
    "aesthetic", "vibe", "vibes", "mashup", "dj", "party song",
    "bollywood", "punjabi song", "haryanvi", "bhojpuri", "rap", "hip hop",
    "diss track", "cypher", "gaming", "gamer", "live stream", "livestream",
    "streamer", "stream highlights", "irl", "twitch", "cs2", "apex legends",
    "rdr2", "elden ring", "spiderman", "marvel", "avengers", "one punch man",
    "hunter x hunter", "hxh", "frieren", "vinland saga", "berserk", "jojo",
    "fairy tail", "black clover", "tokyo ghoul", "mob psycho", "dandadan", "kaiju no 8",
    "oshi no ko", "anime edit", "anime edits", "waifu", "otaku", "cosplay",
    "fifa", "efootball", "ludo king", "bb ki vines", "ashish chanchlani", "elvish yadav",
    "fukra insaan", "techno gamerz", "total gaming", "mortal", "dynamo gaming", "round2hell",
    "harsh beniwal", "sourav joshi", "flying beast", "lakshay chaudhary", "thugesh", "samay raina",
    "indias got latent", "ishowspeed", "kai cenat", "pewdiepie", "technoblade", "dream smp",
    "instagram", "snapchat", "facebook watch", "shorts feed", "motivation edit", "sigma edit",
    "sigma male", "alpha male", "andrew tate", "thug life", "savage", "attitude status",
    "sad song", "breakup song", "love song", "romantic song", "new song", "hit songs",
    "top songs", "gana", "gaana", "dance", "dance video", "choreography",
    "cricket highlights", "match highlights", "wwe", "ufc", "boxing", "fyp",
    "foryou", "animeedit", "onepiece", "demonslayer", "jjk", "dragonball",
    "aot", "attackontitan", "hentai", "rizz", "cringe", "skit",
    "webseries", "cricket", "football",
];

pub const UK_STUDY: &[&str] = &[
    "physics", "chemistry", "maths", "mathematics", "english grammar", "hindi vyakaran",
    "ncert", "rbse", "cbse", "jee", "board exam", "class 12",
    "class 11", "class-12", "class xii", "12th", "11th", "lecture",
    "chapter", "one shot", "oneshot", "revision", "derivation", "numericals",
    "numerical", "solutions", "solution", "exercise", "integration", "differentiation",
    "calculus", "matrices", "determinant", "vector", "probability", "trigonometry",
    "organic", "inorganic", "physical chemistry", "electrostatics", "current electricity", "magnetism",
    "optics", "semiconductor", "thermodynamics", "kinematics", "equilibrium", "electrochemistry",
    "kinetics", "coordination compounds", "aldehyde", "amines", "biomolecules", "polymers",
    "flamingo", "vistas", "aroh", "vitan", "previous year", "pyq",
    "sample paper", "mock test", "syllabus", "tutorial", "how to solve", "explained",
    "concept", "notes", "pdf", "physics wallah", "pw", "khan academy",
    "unacademy", "vedantu", "allen", "study with me", "pomodoro", "marks",
    "important questions", "mcq", "formula", "theorem", "proof", "lesson",
    "course", "learn", "uk-ai", "uk-mock", "uk-pdf mock", "class 9",
    "class 10", "class9", "class10", "class11", "class12", "class ix",
    "class x", "class xi", "9th", "10th", "std 12", "std 11",
    "explanation", "line by line", "summary", "saransh", "bhavarth", "vyakhya",
    "sanchayan", "sanchyan", "kshitij", "kritika", "sparsh", "antra",
    "antral", "hornbill", "snapshots", "first flight", "footprints", "beehive",
    "moments", "jeevan parichay", "jivan parichay", "parichay", "paath", "patha",
    "gadyansh", "padyansh", "question answer", "questions", "mcqs", "derivations",
    "formulas", "ncert solutions", "rajasthan board", "up board", "bihar board", "grammar",
    "vyakaran", "essay", "nibandh", "letter writing", "patra lekhan", "unseen passage",
    "writing section", "article writing", "report writing", "notice writing", "padhai", "determinants",
    "vectors", "full chapter", "complete chapter", "chapter wise", "model paper", "lecture series",
    "class notes", "marathon", "crash course", "sanskrit", "geography", "economics",
    "accountancy", "political science", "physics wallah", "pw", "khan academy", "unacademy",
    "vedantu", "magnet brains", "dear sir", "arvind academy", "neha agrawal", "mohit tyagi",
    "nexttoppers", "next toppers", "apni kaksha", "learnohub", "exphub", "vidyakul",
    "sir tarun rupani", "3blue1brown", "veritasium", "crashcourse", "the organic chemistry tutor", "mit opencourseware",
    "nptel", "cs50", "freecodecamp", "science", "class 9 science", "class 10 science",
    "social science", "sst", "history", "civics", "democratic politics", "contemporary india",
    "economics class", "number systems", "number system", "polynomials", "coordinate geometry", "linear equations",
    "linear equations in two variables", "euclid", "lines and angles", "quadrilaterals", "herons formula", "heron's formula",
    "surface areas and volumes", "real numbers", "quadratic equations", "arithmetic progressions", "areas related to circles", "matter in our surroundings",
    "is matter around us pure", "atoms and molecules", "structure of the atom", "force and laws of motion", "work and energy", "chemical reactions and equations",
    "acids bases and salts", "metals and non-metals", "carbon and its compounds", "light reflection and refraction", "the human eye", "magnetic effects of electric current",
    "sets", "relations and functions", "complex numbers", "permutations and combinations", "binomial theorem", "sequences and series",
    "straight lines", "conic sections", "limits and derivatives", "units and measurement", "motion in a straight line", "motion in a plane",
    "laws of motion", "system of particles", "rotational motion", "mechanical properties", "thermal properties", "kinetic theory",
    "oscillations", "some basic concepts of chemistry", "classification of elements", "chemical bonding", "states of matter", "redox reactions",
    "hydrocarbons", "p-block", "s-block", "d and f block", "haloalkanes", "alcohols phenols",
    "hydrogen", "beehive", "moments", "first flight", "footprints without feet", "kshitij",
    "kritika", "sparsh", "sanchayan", "class 9 maths", "class 10 maths", "class 11 maths",
    "class 11 physics", "class 11 chemistry", "class 9 english", "class 10 english", "class 11 english", "class 9 hindi",
    "class 10 hindi", "class 11 hindi",
];

pub const UK_HARD: &[&str] = &[
    "biology", "bio", "biologia", "botany", "zoology", "neet biology",
    "neet bio", "aiims", "ncert biology", "biology class", "biology lecture",
    "human reproduction", "reproductive health", "reproduction in organisms", "sexual reproduction in flowering plants", "principles of inheritance", "inheritance and variation",
    "molecular basis of inheritance", "evolution", "human health and disease", "microbes in human welfare", "biotechnology", "biotechnology principles",
    "organisms and populations", "ecosystem", "biodiversity", "biodiversity and conservation", "cell the unit of life", "cell cycle",
    "cell division", "plant kingdom", "animal kingdom", "morphology of flowering plants", "anatomy of flowering plants", "structural organisation in animals",
    "photosynthesis", "photosynthesis in higher plants", "respiration in plants", "plant growth and development", "breathing and exchange of gases", "body fluids and circulation",
    "excretory products", "locomotion and movement", "neural control", "chemical coordination", "the living world", "biological classification",
    "fundamental unit of life", "the fundamental unit of life", "tissues", "diversity in living organisms", "why do we fall ill", "improvement in food resources",
    "life processes", "control and coordination", "how do organisms reproduce", "heredity", "heredity and evolution", "our environment",
    "genetics", "mendel", "dna replication", "human physiology", "plant physiology", "digestion and absorption",
    "cell biology", "vipin sharma", "seep pahuja", "garima goel", "ritu rattewal", "tarun grover",
    "samapti sinha", "rakshita singh", "biomentors", "bio mentors", "gargi singh", "akansha karnwal",
    "biology wallah", "neet adda", "neet wallah", "competition wallah biology", "ankit sir biology", "pradeep sir biology",
    "shivani mam biology", "bio by", "biology by", "phonk", "phonkk", "phonkkk",
    "fonk", "ph0nk", "brazilian phonk", "brazilianphonk", "funk", "montagem",
    "funk mix", "phonk mix", "gym phonk", "drift phonk", "slowed", "reverb",
    "spedup", "sped up", "slowed reverb", "slowedreverb", "slowed + reverb", "nightcore",
    "yala", "yalla", "hentai", "shorts", "#shorts", "reels",
];

pub const CAT_SONGS_WORDS: &[&str] = &[
    "song", "songs", "lyrics", "lyrical", "lyric video", "music video",
    "official video", "official audio", "audio song", "jukebox", "remix", "lofi",
    "lo-fi", "letra", "traduccion", "traducción", "432hz", "528hz",
    "8d", "8d audio", "calm down", "rema", "album", "playlist",
    "sad song", "love song", "romantic song", "punjabi song", "haryanvi", "bhojpuri",
    "bollywood", "rap", "rapper", "hip hop", "mashup", "cover song",
    "karaoke", "dj", "arijit singh", "honey singh", "badshah", "diljit",
    "ap dhillon", "karan aujla", "sidhu moose wala", "emiway", "divine", "mc stan",
    "raftaar", "bgm", "ost", "gana", "gaana", "new song",
    "hit songs", "top songs", "party song", "dance", "dance video",
];

pub const CAT_COMEDY_WORDS: &[&str] = &[
    "funny", "comedy", "prank", "pranks", "roast", "meme",
    "memes", "standup", "stand up", "skit", "ashu bhandari", "carryminati",
    "bb ki vines", "ashish chanchlani", "harsh beniwal", "round2hell", "fukra insaan", "elvish yadav",
    "triggered insaan", "samay raina", "kapil sharma", "tmkoc", "taarak mehta", "tarak mehta",
    "jethalal", "mr bean", "cringe", "rizz", "indias got latent",
];

pub const CAT_EDITS_WORDS: &[&str] = &[
    "edit", "edits", "sigma", "sigma edit", "gigachad", "attitude",
    "attitude status", "status", "whatsapp status", "dark edit", "cold", "cold edit",
    "chashma", "chasma", "aesthetic", "villain", "badass", "alpha male",
    "sigma male", "thug life", "savage", "meta edit", "motivation edit", "andrew tate",
    "vibe", "vibes",
];

pub const CAT_MOVIES_WORDS: &[&str] = &[
    "movie", "movies", "full movie", "web series", "webseries", "trailer",
    "teaser", "episode", "season", "dubbed", "hindi dubbed", "netflix",
    "prime video", "hotstar", "bigg boss", "reality show", "serial", "drama",
    "kdrama", "k-drama", "movie review", "south movie", "watch online",
];

pub const CAT_CARTOONS_WORDS: &[&str] = &[
    "cartoon", "cartoons", "anime", "amv", "motu patlu", "doraemon",
    "shinchan", "chhota bheem", "oggy", "pokemon", "sonic", "gang",
    "gattu battu", "shiva cartoon", "naruto", "one piece", "demon slayer", "jujutsu kaisen",
    "dragon ball", "solo leveling",
];

pub const CAT_GAMING_WORDS: &[&str] = &[
    "gaming", "gameplay", "gamer", "gta", "minecraft", "free fire",
    "freefire", "bgmi", "pubg", "fortnite", "roblox", "valorant",
    "techno gamerz", "total gaming", "mortal", "live stream", "livestream", "streamer",
];

pub const CAT_TECH_WORDS: &[&str] = &[
    "unboxing", "tech review", "phone review", "camera test", "technical guruji", "tech burner",
    "techburner", "technology gyan", "trakin tech", "geekyranjit", "mrwhosetheboss", "mkbhd",
    "unbox therapy", "iphone", "samsung galaxy", "smartphone", "gadget", "gadgets",
    "best phone", "counting unit",
];

pub const CAT_VLOGS_WORDS: &[&str] = &[
    "vlog", "vlogs", "daily vlog", "family vlog", "travel vlog", "challenge",
    "24 hours", "mrbeast", "sourav joshi", "flying beast", "lakshay chaudhary",
];

pub const CAT_BEAUTY_WORDS: &[&str] = &[
    "makeup", "make up", "grwm", "get ready with me", "skincare", "arishfa",
    "arishfa khan", "outfit", "fashion", "haul", "hairstyle",
];

pub const CAT_OTHER_WORDS: &[&str] = &[
    "reaction", "reacts", "podcast", "gossip", "controversy", "exposed",
];

pub const UK_CATS: &[CategoryDef] = &[
    CategoryDef {
        id: "songs",
        name: "Songs & music",
        ex: "Songs, lyrics, remixes, rap, playlists",
        words: CAT_SONGS_WORDS,
        extends_fun: false,
    },
    CategoryDef {
        id: "comedy",
        name: "Comedy & pranks",
        ex: "Funny videos, roasts, memes, skits, TMKOC",
        words: CAT_COMEDY_WORDS,
        extends_fun: false,
    },
    CategoryDef {
        id: "edits",
        name: "Dark edits & attitude",
        ex: "Sigma, cold, chashma, attitude, status edits",
        words: CAT_EDITS_WORDS,
        extends_fun: false,
    },
    CategoryDef {
        id: "movies",
        name: "Movies & web series",
        ex: "Movies, trailers, episodes, reality shows",
        words: CAT_MOVIES_WORDS,
        extends_fun: false,
    },
    CategoryDef {
        id: "cartoons",
        name: "Cartoons & anime",
        ex: "Motu Patlu, Doraemon, Shinchan, Sonic, anime",
        words: CAT_CARTOONS_WORDS,
        extends_fun: false,
    },
    CategoryDef {
        id: "gaming",
        name: "Gaming",
        ex: "Gameplay, GTA, Minecraft, Free Fire, BGMI",
        words: CAT_GAMING_WORDS,
        extends_fun: false,
    },
    CategoryDef {
        id: "tech",
        name: "Tech reviews & unboxing",
        ex: "Phone reviews, unboxing, Technical Guruji, Tech Burner",
        words: CAT_TECH_WORDS,
        extends_fun: false,
    },
    CategoryDef {
        id: "vlogs",
        name: "Vlogs & challenges",
        ex: "Daily vlogs, MrBeast, 24-hour challenges",
        words: CAT_VLOGS_WORDS,
        extends_fun: false,
    },
    CategoryDef {
        id: "beauty",
        name: "Makeup & fashion",
        ex: "Makeup, GRWM, skincare, hauls",
        words: CAT_BEAUTY_WORDS,
        extends_fun: false,
    },
    CategoryDef {
        id: "other",
        name: "Other time-wasters",
        ex: "Reactions, podcasts, sports highlights, viral clips",
        words: CAT_OTHER_WORDS,
        extends_fun: true,
    },
];
