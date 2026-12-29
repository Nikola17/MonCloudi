/* Exact 32 Netflix-style illustrated avatars matching PC ProfileAvatars.kt 1:1 */
(function (root) {
  'use strict';

  var CATEGORIES = [
    { id: 'Classics', label: 'Classiques' },
    { id: 'Animals', label: 'Animaux' },
    { id: 'Cinema', label: 'Cinéma & Pop' },
    { id: 'Vibes', label: 'Ambiance & Loisirs' }
  ];

  var ALL = [
    // 1. Classiques (8)
    { id: 'classic_smile', label: 'Sourire Bleu', category: 'Classics', bgTop: '#3B82F6', bgBottom: '#1D4ED8' },
    { id: 'classic_wink', label: "Clin d'œil Rose", category: 'Classics', bgTop: '#EC4899', bgBottom: '#BE185D' },
    { id: 'classic_cool', label: 'Cool Sunset', category: 'Classics', bgTop: '#FB923C', bgBottom: '#EA580C' },
    { id: 'classic_star', label: 'Étoile Violette', category: 'Classics', bgTop: '#8B5CF6', bgBottom: '#5B21B6' },
    { id: 'classic_heart', label: 'Cœur Corail', category: 'Classics', bgTop: '#F43F5E', bgBottom: '#BE123C' },
    { id: 'classic_happy', label: 'Joyeux Menthe', category: 'Classics', bgTop: '#10B981', bgBottom: '#047857' },
    { id: 'classic_dream', label: 'Rêveur Nuit', category: 'Classics', bgTop: '#4F46E5', bgBottom: '#1E1B4B' },
    { id: 'classic_3d', label: 'Cinéphile 3D', category: 'Classics', bgTop: '#F59E0B', bgBottom: '#B45309' },

    // 2. Animaux (8)
    { id: 'animal_cat', label: 'Chat', category: 'Animals', bgTop: '#FDA4AF', bgBottom: '#E11D48' },
    { id: 'animal_fox', label: 'Renard', category: 'Animals', bgTop: '#14B8A6', bgBottom: '#0F766E' },
    { id: 'animal_panda', label: 'Panda', category: 'Animals', bgTop: '#6EE7B7', bgBottom: '#059669' },
    { id: 'animal_bear', label: 'Ours', category: 'Animals', bgTop: '#38BDF8', bgBottom: '#0284C7' },
    { id: 'animal_bunny', label: 'Lapin', category: 'Animals', bgTop: '#C084FC', bgBottom: '#7E22CE' },
    { id: 'animal_owl', label: 'Hibou', category: 'Animals', bgTop: '#6366F1', bgBottom: '#312E81' },
    { id: 'animal_penguin', label: 'Pingouin', category: 'Animals', bgTop: '#22D3EE', bgBottom: '#0369A1' },
    { id: 'animal_frog', label: 'Grenouille', category: 'Animals', bgTop: '#84CC16', bgBottom: '#3F6212' },

    // 3. Cinéma & Pop (8)
    { id: 'pop_robot', label: 'Robot', category: 'Cinema', bgTop: '#06B6D4', bgBottom: '#1E40AF' },
    { id: 'pop_alien', label: 'Alien', category: 'Cinema', bgTop: '#34D399', bgBottom: '#065F46' },
    { id: 'pop_astronaut', label: 'Astronaute', category: 'Cinema', bgTop: '#1E293B', bgBottom: '#0F172A' },
    { id: 'pop_ghost', label: 'Fantôme', category: 'Cinema', bgTop: '#9333EA', bgBottom: '#4C1D95' },
    { id: 'pop_ninja', label: 'Ninja', category: 'Cinema', bgTop: '#DC2626', bgBottom: '#7F1D1D' },
    { id: 'pop_crown', label: 'Royal', category: 'Cinema', bgTop: '#7C3AED', bgBottom: '#3B0764' },
    { id: 'pop_popcorn', label: 'Pop-corn', category: 'Cinema', bgTop: '#EF4444', bgBottom: '#991B1B' },
    { id: 'pop_clapper', label: 'Clap Ciné', category: 'Cinema', bgTop: '#475569', bgBottom: '#1E293B' },

    // 4. Ambiance & Loisirs (8)
    { id: 'vibe_sakura', label: 'Fleur Sakura', category: 'Vibes', bgTop: '#F472B6', bgBottom: '#DB2777' },
    { id: 'vibe_butterfly', label: 'Papillon', category: 'Vibes', bgTop: '#A855F7', bgBottom: '#EC4899' },
    { id: 'vibe_saturn', label: 'Saturne', category: 'Vibes', bgTop: '#312E81', bgBottom: '#0F172A' },
    { id: 'vibe_gamer', label: 'Gamer', category: 'Vibes', bgTop: '#6D28D9', bgBottom: '#312E81' },
    { id: 'vibe_music', label: 'Musique', category: 'Vibes', bgTop: '#0EA5E9', bgBottom: '#0D9488' },
    { id: 'vibe_sport', label: 'Sport', category: 'Vibes', bgTop: '#22C55E', bgBottom: '#15803D' },
    { id: 'vibe_coffee', label: 'Cosy', category: 'Vibes', bgTop: '#D97706', bgBottom: '#78350F' },
    { id: 'vibe_flame', label: 'Flamme', category: 'Vibes', bgTop: '#F97316', bgBottom: '#B91C1C' }
  ];

  var BY_ID = {};
  for (var i = 0; i < ALL.length; i++) BY_ID[ALL[i].id] = ALL[i];

  function find(id) {
    return id && BY_ID[id] ? BY_ID[id] : null;
  }

  function pickUnused(existing) {
    var used = {};
    for (var j = 0; j < (existing || []).length; j++) used[existing[j].avatar] = true;
    for (var k = 0; k < ALL.length; k++) {
      if (!used[ALL[k].id]) return ALL[k];
    }
    return ALL[(existing ? existing.length : 0) % ALL.length];
  }

  function glyphFor(id) {
    switch (id) {
      case 'classic_smile':
        return '<circle cx="34" cy="40" r="6" fill="#fff"/><circle cx="66" cy="40" r="6" fill="#fff"/><path d="M26 58 Q50 78 74 58" fill="none" stroke="#fff" stroke-width="6.5" stroke-linecap="round"/>';
      case 'classic_wink':
        return '<circle cx="34" cy="40" r="6" fill="#fff"/><path d="M58 40 Q66 32 74 40" fill="none" stroke="#fff" stroke-width="5.5" stroke-linecap="round"/><path d="M27 59 Q50 77 73 59" fill="none" stroke="#fff" stroke-width="6" stroke-linecap="round"/>';
      case 'classic_cool':
        return '<rect x="18" y="30" width="28" height="17" rx="5" fill="#111"/><rect x="54" y="30" width="28" height="17" rx="5" fill="#111"/><line x1="46" y1="36" x2="54" y2="36" stroke="#111" stroke-width="4"/><path d="M30 62 Q50 76 70 60" fill="none" stroke="#fff" stroke-width="6" stroke-linecap="round"/>';
      case 'classic_star':
        return '<polygon points="50,18 59,38 81,40 64,54 69,76 50,64 31,76 36,54 19,40 41,38" fill="#FDE047"/>';
      case 'classic_heart':
        return '<path d="M50 78 C22 60 16 40 28 28 C37 20 46 25 50 33 C54 25 63 20 72 28 C84 40 78 60 50 78 Z" fill="#fff"/>';
      case 'classic_happy':
        return '<path d="M26 42 Q34 30 42 42" fill="none" stroke="#fff" stroke-width="5.5" stroke-linecap="round"/><path d="M58 42 Q66 30 74 42" fill="none" stroke="#fff" stroke-width="5.5" stroke-linecap="round"/><path d="M26 56 Q50 82 74 56 Z" fill="#fff"/>';
      case 'classic_dream':
        return '<path d="M60 22 A26 26 0 1 0 78 66 A20 20 0 1 1 60 22 Z" fill="#FEF08A"/><circle cx="72" cy="30" r="3" fill="#fff"/><circle cx="62" cy="40" r="2" fill="#fff"/>';
      case 'classic_3d':
        return '<rect x="16" y="31" width="68" height="22" rx="4" fill="#fff"/><rect x="21" y="35" width="25" height="14" rx="2" fill="#EF4444"/><rect x="54" y="35" width="25" height="14" rx="2" fill="#06B6D4"/><path d="M34 65 Q50 76 66 65" fill="none" stroke="#fff" stroke-width="5.5" stroke-linecap="round"/>';
      case 'animal_cat':
        return '<polygon points="22,42 26,18 44,32" fill="#fff"/><polygon points="78,42 74,18 56,32" fill="#fff"/><circle cx="50" cy="54" r="26" fill="#fff"/><circle cx="40" cy="50" r="3.8" fill="#1F2937"/><circle cx="60" cy="50" r="3.8" fill="#1F2937"/><polygon points="46,57 54,57 50,62" fill="#FB7185"/>';
      case 'animal_fox':
        return '<polygon points="20,46 26,18 46,34" fill="#F97316"/><polygon points="80,46 74,18 54,34" fill="#F97316"/><polygon points="20,46 80,46 50,80" fill="#FB923C"/><polygon points="34,58 66,58 50,80" fill="#fff"/><circle cx="38" cy="48" r="3.5" fill="#111"/><circle cx="62" cy="48" r="3.5" fill="#111"/><circle cx="50" cy="76" r="4" fill="#111"/>';
      case 'animal_panda':
        return '<circle cx="28" cy="28" r="10" fill="#111"/><circle cx="72" cy="28" r="10" fill="#111"/><circle cx="50" cy="54" r="26" fill="#fff"/><ellipse cx="38" cy="50" rx="7" ry="9" fill="#111"/><ellipse cx="62" cy="50" rx="7" ry="9" fill="#111"/><circle cx="39" cy="49" r="2.5" fill="#fff"/><circle cx="61" cy="49" r="2.5" fill="#fff"/><ellipse cx="50" cy="60" rx="5" ry="3.5" fill="#111"/>';
      case 'animal_bear':
        return '<circle cx="27" cy="29" r="10" fill="#92400E"/><circle cx="73" cy="29" r="10" fill="#92400E"/><circle cx="50" cy="54" r="26" fill="#B45309"/><ellipse cx="50" cy="60" rx="12" ry="9" fill="#FDE68A"/><circle cx="39" cy="48" r="3.5" fill="#111"/><circle cx="61" cy="48" r="3.5" fill="#111"/><ellipse cx="50" cy="56" rx="4.5" ry="3" fill="#111"/>';
      case 'animal_bunny':
        return '<ellipse cx="38" cy="26" rx="7" ry="18" fill="#fff"/><ellipse cx="62" cy="26" rx="7" ry="18" fill="#fff"/><ellipse cx="38" cy="26" rx="3.5" ry="11" fill="#F9A8D4"/><ellipse cx="62" cy="26" rx="3.5" ry="11" fill="#F9A8D4"/><circle cx="50" cy="58" r="23" fill="#fff"/><circle cx="41" cy="55" r="3.5" fill="#111"/><circle cx="59" cy="55" r="3.5" fill="#111"/><circle cx="50" cy="61" r="3" fill="#F472B6"/>';
      case 'animal_owl':
        return '<circle cx="50" cy="54" r="26" fill="#E0E7FF"/><circle cx="38" cy="48" r="10" fill="#fff" stroke="#4338CA" stroke-width="3"/><circle cx="62" cy="48" r="10" fill="#fff" stroke="#4338CA" stroke-width="3"/><circle cx="38" cy="48" r="4.5" fill="#111"/><circle cx="62" cy="48" r="4.5" fill="#111"/><polygon points="45,56 55,56 50,65" fill="#F59E0B"/>';
      case 'animal_penguin':
        return '<ellipse cx="50" cy="56" rx="24" ry="27" fill="#1E293B"/><ellipse cx="50" cy="62" rx="16" ry="19" fill="#fff"/><circle cx="40" cy="46" r="3.5" fill="#fff"/><circle cx="60" cy="46" r="3.5" fill="#fff"/><polygon points="44,52 56,52 50,61" fill="#F97316"/>';
      case 'animal_frog':
        return '<circle cx="33" cy="36" r="10" fill="#BEF264"/><circle cx="67" cy="36" r="10" fill="#BEF264"/><ellipse cx="50" cy="58" rx="28" ry="20" fill="#BEF264"/><circle cx="33" cy="36" r="4" fill="#111"/><circle cx="67" cy="36" r="4" fill="#111"/><path d="M32 60 Q50 72 68 60" fill="none" stroke="#14532D" stroke-width="4.5" stroke-linecap="round"/>';
      case 'pop_robot':
        return '<line x1="50" y1="16" x2="50" y2="28" stroke="#E2E8F0" stroke-width="4"/><circle cx="50" cy="15" r="4.5" fill="#FACC15"/><rect x="24" y="28" width="52" height="44" rx="10" fill="#E2E8F0"/><rect x="31" y="38" width="38" height="14" rx="5" fill="#0F172A"/><circle cx="41" cy="45" r="4" fill="#38BDF8"/><circle cx="59" cy="45" r="4" fill="#38BDF8"/><rect x="37" y="59" width="26" height="5" rx="2.5" fill="#475569"/>';
      case 'pop_alien':
        return '<ellipse cx="50" cy="52" rx="24" ry="28" fill="#A7F3D0"/><ellipse cx="38" cy="48" rx="7" ry="10" transform="rotate(-18 38 48)" fill="#064E3B"/><ellipse cx="62" cy="48" rx="7" ry="10" transform="rotate(18 62 48)" fill="#064E3B"/><path d="M43 66 Q50 71 57 66" fill="none" stroke="#064E3B" stroke-width="3.5" stroke-linecap="round"/>';
      case 'pop_astronaut':
        return '<circle cx="50" cy="50" r="28" fill="#F8FAFC"/><ellipse cx="50" cy="50" rx="20" ry="16" fill="#0EA5E9"/><path d="M36 44 Q42 38 50 40" fill="none" stroke="#fff" stroke-width="3" stroke-linecap="round" opacity="0.8"/>';
      case 'pop_ghost':
        return '<path d="M26 76 L26 46 A24 24 0 0 1 74 46 L74 76 L64 68 L56 76 L50 68 L44 76 L36 68 Z" fill="#fff"/><circle cx="41" cy="47" r="4.5" fill="#3B0764"/><circle cx="59" cy="47" r="4.5" fill="#3B0764"/>';
      case 'pop_ninja':
        return '<circle cx="50" cy="52" r="27" fill="#111827"/><rect x="24" y="40" width="52" height="16" rx="7" fill="#FDE68A"/><rect x="22" y="34" width="56" height="8" fill="#EF4444"/><circle cx="39" cy="48" r="3.8" fill="#111"/><circle cx="61" cy="48" r="3.8" fill="#111"/>';
      case 'pop_crown':
        return '<polygon points="20,68 24,34 40,48 50,26 60,48 76,34 80,68" fill="#FACC15"/><rect x="20" y="68" width="60" height="8" rx="3" fill="#EAB308"/><circle cx="50" cy="58" r="4" fill="#EF4444"/>';
      case 'pop_popcorn':
        return '<circle cx="36" cy="36" r="10" fill="#FEF9C3"/><circle cx="50" cy="30" r="11" fill="#FEF08A"/><circle cx="64" cy="36" r="10" fill="#FEF9C3"/><polygon points="28,42 72,42 65,80 35,80" fill="#fff"/><polygon points="38,42 46,42 44,80 39,80" fill="#DC2626"/><polygon points="54,42 62,42 60,80 55,80" fill="#DC2626"/>';
      case 'pop_clapper':
        return '<rect x="22" y="42" width="56" height="36" rx="4" fill="#0F172A"/><polygon points="20,38 76,26 79,38 23,50" fill="#F8FAFC"/><line x1="34" y1="35" x2="40" y2="46" stroke="#0F172A" stroke-width="5"/><line x1="52" y1="31" x2="58" y2="42" stroke="#0F172A" stroke-width="5"/>';
      case 'vibe_sakura':
        return '<circle cx="50" cy="32" r="12" fill="#FFF1F2"/><circle cx="67" cy="45" r="12" fill="#FFF1F2"/><circle cx="60" cy="65" r="12" fill="#FFF1F2"/><circle cx="40" cy="65" r="12" fill="#FFF1F2"/><circle cx="33" cy="45" r="12" fill="#FFF1F2"/><circle cx="50" cy="50" r="8" fill="#FDE047"/>';
      case 'vibe_butterfly':
        return '<ellipse cx="34" cy="42" rx="16" ry="13" fill="#FDE047"/><ellipse cx="66" cy="42" rx="16" ry="13" fill="#FDE047"/><ellipse cx="37" cy="62" rx="12" ry="10" fill="#F9A8D4"/><ellipse cx="63" cy="62" rx="12" ry="10" fill="#F9A8D4"/><rect x="47" y="30" width="6" height="42" rx="3" fill="#1E1B4B"/>';
      case 'vibe_saturn':
        return '<circle cx="50" cy="50" r="20" fill="#FBBF24"/><ellipse cx="50" cy="50" rx="36" ry="10" transform="rotate(-20 50 50)" fill="none" stroke="#E0E7FF" stroke-width="5"/>';
      case 'vibe_gamer':
        return '<rect x="18" y="36" width="64" height="32" rx="16" fill="#F8FAFC"/><line x1="34" y1="45" x2="34" y2="59" stroke="#312E81" stroke-width="4.5"/><line x1="27" y1="52" x2="41" y2="52" stroke="#312E81" stroke-width="4.5"/><circle cx="63" cy="47" r="3.5" fill="#EC4899"/><circle cx="70" cy="54" r="3.5" fill="#22C55E"/>';
      case 'vibe_music':
        return '<path d="M40 66 L40 28 L70 22 L70 60" fill="none" stroke="#fff" stroke-width="6" stroke-linejoin="round"/><circle cx="34" cy="68" r="8" fill="#fff"/><circle cx="64" cy="62" r="8" fill="#fff"/>';
      case 'vibe_sport':
        return '<circle cx="50" cy="50" r="26" fill="#fff"/><polygon points="50,36 62,45 57,59 43,59 38,45" fill="#111827"/>';
      case 'vibe_coffee':
        return '<rect x="26" y="42" width="40" height="32" rx="6" fill="#FFFBEB"/><path d="M66 48 H74 A7 7 0 0 1 74 62 H66" fill="none" stroke="#FFFBEB" stroke-width="5"/><path d="M38 32 Q35 24 40 20 M50 32 Q47 24 52 20" fill="none" stroke="#FDE68A" stroke-width="3.5" stroke-linecap="round"/>';
      case 'vibe_flame':
        return '<path d="M50 18 C64 34 74 46 70 62 C67 74 58 80 50 80 C40 80 30 72 30 58 C30 46 38 36 42 32 C42 40 46 42 48 38 C50 32 48 24 50 18 Z" fill="#FEF08A"/><path d="M50 48 C58 56 60 64 56 72 C53 76 47 76 44 72 C40 66 44 56 50 48 Z" fill="#F97316"/>';
      default:
        return '';
    }
  }

  function renderAvatarHtml(avatarId, fallbackColor, fallbackName, sizePx, radiusPercent) {
    var s = sizePx || 46;
    var r = typeof radiusPercent === 'number' ? radiusPercent : 20;
    var spec = find(avatarId);
    if (!spec) {
      var bg = fallbackColor || '#3D50FA';
      var letter = (fallbackName || 'M').trim().charAt(0).toUpperCase() || 'M';
      return '<div class="avatar-tile" style="width:' + s + 'px;height:' + s + 'px;border-radius:' + r + '%;background:' + bg + ';font-size:' + Math.round(s * 0.45) + 'px;">' + letter + '</div>';
    }
    var gradId = 'av_' + spec.id + '_' + s + '_' + Math.floor(Math.random() * 100000);
    return '<div class="avatar-tile" style="width:' + s + 'px;height:' + s + 'px;border-radius:' + r + '%;overflow:hidden;">' +
      '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100" width="' + s + '" height="' + s + '">' +
      '<defs><linearGradient id="' + gradId + '" x1="0" y1="0" x2="0" y2="1">' +
      '<stop offset="0%" stop-color="' + spec.bgTop + '"/>' +
      '<stop offset="100%" stop-color="' + spec.bgBottom + '"/>' +
      '</linearGradient></defs>' +
      '<rect width="100" height="100" fill="url(#' + gradId + ')"/>' +
      glyphFor(spec.id) +
      '</svg></div>';
  }

  var api = {
    INITIAL_ID: 'initial',
    categories: CATEGORIES,
    all: ALL,
    find: find,
    pickUnused: pickUnused,
    renderAvatarHtml: renderAvatarHtml
  };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.MonCloudiAvatars = api;
})(typeof window !== 'undefined' ? window : globalThis);
