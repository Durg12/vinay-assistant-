// HINT: यह फाइल 5-स्टेप Boss वॉइस सैंपल, एक-बार फिंगरप्रिंट अनलॉक, लगातार बैकग्राउंड माइक और सभी 4 पेजों को चलाती है

var VinayNative = (window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.VinayAssistant) ? window.Capacitor.Plugins.VinayAssistant : null;
var isVoiceUnlocked = false;
var isMicContinuous = false;
var currentSampleStep = 0;

var BOSS_PHRASES = [
  '1/5: बोलिए — "हैलो विनया, मैं बॉस हूँ"',
  '2/5: बोलिए — "मेरा मोबाइल लॉक कर दो"',
  '3/5: बोलिए — "YouTube पर मेरा मनपसंद गाना बजा दो"',
  '4/5: बोलिए — "फोन उठाओ या काट दो"',
  '5/5: बोलिए — "विनया यह बात हमेशा याद रखना"'
];

function showBottomWave(show) {
  var wave = document.getElementById('bottom-wave-bar');
  if (show) wave.classList.remove('hidden');
  else wave.classList.add('hidden');
}

function speakText(text) {
  if (VinayNative && VinayNative.speak) {
    VinayNative.speak({ text: text });
    return;
  }
  if ('speechSynthesis' in window) {
    window.speechSynthesis.cancel();
    var utter = new SpeechSynthesisUtterance(text);
    utter.lang = 'hi-IN';
    window.speechSynthesis.speak(utter);
  }
}

function refreshBossEnrollmentUI(enrolled) {
  var statusEl = document.getElementById('boss-voice-status');
  var recBtn = document.getElementById('record-boss-btn');
  var resetBtn = document.getElementById('reset-boss-btn');
  if (enrolled) {
    statusEl.textContent = 'स्थिति: Boss के 5 वॉइस सैंपल सेव हैं (बदलने के लिए रीसेट करें)';
    recBtn.textContent = 'Boss वॉइस सेव हो चुकी है ✓';
    recBtn.disabled = true;
    if (resetBtn) resetBtn.classList.remove('hidden');
  } else {
    statusEl.textContent = BOSS_PHRASES[currentSampleStep] || BOSS_PHRASES[0];
    recBtn.textContent = 'सैंपल ' + (currentSampleStep + 1) + ' / 5 रिकॉर्ड करें';
    recBtn.disabled = !isVoiceUnlocked;
    if (resetBtn) resetBtn.classList.add('hidden');
  }
}

function lockVoicesSection() {
  isVoiceUnlocked = false;
  document.getElementById('boss-badge').textContent = 'Boss Locked';
  document.getElementById('lock-hint').textContent = 'वॉइस प्रोफ़ाइल बदलने के लिए फिंगरप्रिंट से अनलॉक करें।';
  document.getElementById('unlock-voice-btn').textContent = 'फिंगरप्रिंट से अनलॉक करें';
  document.getElementById('voice-editor-box').classList.add('locked-box');
  document.getElementById('guest-editor-box').classList.add('locked-box');
  var ids = ['record-boss-btn', 'reset-boss-btn', 'guest-name-input', 'guest-limit-select', 'add-guest-btn'];
  for (var i = 0; i < ids.length; i++) {
    var el = document.getElementById(ids[i]);
    if (el) el.disabled = true;
  }
}

if (VinayNative) {
  VinayNative.requestAllPermissions();
  VinayNative.getSystemSummary().then(function (info) {
    var badge = document.getElementById('apps-count-text');
    if (badge && info) badge.textContent = 'स्कैन किए गए ऐप्स: ' + info.appCount;
    if (info && info.bossEnrolled) {
      localStorage.setItem('vinay_boss_voice_saved', 'true');
      refreshBossEnrollmentUI(true);
    }
  });

  VinayNative.addListener('micStateChanged', function (data) {
    isMicContinuous = !!(data && data.active);
    var micBtn = document.getElementById('mic-btn');
    var statusText = document.getElementById('status-text');
    if (isMicContinuous) {
      micBtn.classList.add('listening');
      showBottomWave(true);
      statusText.textContent = 'माइक बैकग्राउंड में लगातार चालू है ("माइक बंद कर दो" बोलें)';
    } else {
      micBtn.classList.remove('listening');
      showBottomWave(false);
      statusText.textContent = 'शुरू करने के लिए माइक दबाएं';
    }
  });

  VinayNative.addListener('voiceResult', function (data) {
    if (data && data.text) {
      document.getElementById('status-text').textContent = 'सुना गया: "' + data.text + '"';
      addRecentLog(data.text);
    }
  });
}

function addRecentLog(msg) {
  var list = document.getElementById('recent-list');
  var li = document.createElement('li');
  li.textContent = msg;
  list.insertBefore(li, list.firstChild);
  if (list.children.length > 6) list.removeChild(list.lastElementChild);
}

var pitchSlider = document.getElementById('pitch-slider');
var speedSlider = document.getElementById('speed-slider');
function updateTtsParams() {
  var p = parseFloat(pitchSlider.value);
  var s = parseFloat(speedSlider.value);
  document.getElementById('pitch-val').textContent = p.toFixed(1);
  document.getElementById('speed-val').textContent = s.toFixed(1);
  if (VinayNative && VinayNative.setVoiceParams) VinayNative.setVoiceParams({ pitch: p, speed: s });
}
pitchSlider.addEventListener('input', updateTtsParams);
speedSlider.addEventListener('input', updateTtsParams);

var navBtns = document.querySelectorAll('.nav-btn');
for (var k = 0; k < navBtns.length; k++) {
  navBtns[k].addEventListener('click', function () {
    var target = this.getAttribute('data-tab');
    if (target !== 'tab-voices' && isVoiceUnlocked) lockVoicesSection();
    var allBtns = document.querySelectorAll('.nav-btn');
    var allPanels = document.querySelectorAll('.tab-panel');
    for (var m = 0; m < allBtns.length; m++) allBtns[m].classList.remove('active');
    for (var n = 0; n < allPanels.length; n++) allPanels[n].classList.remove('active');
    this.classList.add('active');
    document.getElementById(target).classList.add('active');
  });
}

var micBtn = document.getElementById('mic-btn');
micBtn.addEventListener('click', function () {
  if (!VinayNative) return;
  if (isMicContinuous) VinayNative.stopListening();
  else VinayNative.startListening();
});

document.getElementById('btn-test-voice').addEventListener('click', function () {
  speakText('नमस्ते बॉस, अब बैकग्राउंड सर्विस और वेव एनीमेशन ऐप बंद होने पर भी काम करेंगे।');
});
document.getElementById('btn-test-song').addEventListener('click', function () {
  var fav = localStorage.getItem('vinay_fav_song') || 'Arijit Singh hits';
  speakText('Boss, मैंने यह गाना open कर दिया हूँ: ' + fav);
});
document.getElementById('btn-test-call').addEventListener('click', function () {
  speakText('सर, राहुल का phone आया है, क्या मैं phone उठा दूँ?');
});
document.getElementById('btn-test-read').addEventListener('click', function () {
  var glow = document.getElementById('screen-read-glow');
  glow.classList.remove('hidden');
  speakText('मैं इस पेज को पढ़ रही हूँ। यहाँ बॉस सुरक्षा और स्मार्ट मेमोरी की जानकारी है।');
  setTimeout(function () { glow.classList.add('hidden'); }, 4500);
});

// HINT: केवल एक बार फिंगरप्रिंट सत्यापन (अनलॉक होते ही बटन "लॉक करें" बन जाएगा)
var fingerBusy = false;
document.getElementById('unlock-voice-btn').addEventListener('click', function () {
  if (isVoiceUnlocked) {
    lockVoicesSection();
    return;
  }
  if (!VinayNative || fingerBusy) return;
  fingerBusy = true;
  VinayNative.verifyFingerprint().then(function (res) {
    fingerBusy = false;
    if (res && res.verified) {
      isVoiceUnlocked = true;
      document.getElementById('boss-badge').textContent = 'Boss Verified';
      document.getElementById('lock-hint').textContent = 'अनलॉक सफल! अब आप बदलाव कर सकते हैं।';
      document.getElementById('unlock-voice-btn').textContent = 'वॉइस सेटिंग्स लॉक करें';
      document.getElementById('voice-editor-box').classList.remove('locked-box');
      document.getElementById('guest-editor-box').classList.remove('locked-box');
      var ids = ['reset-boss-btn', 'guest-name-input', 'guest-limit-select', 'add-guest-btn'];
      for (var i = 0; i < ids.length; i++) {
        var el = document.getElementById(ids[i]);
        if (el) el.disabled = false;
      }
      refreshBossEnrollmentUI(localStorage.getItem('vinay_boss_voice_saved') === 'true');
      speakText('फिंगरप्रिंट सत्यापन सफल।');
    }
  }).catch(function () {
    fingerBusy = false;
    speakText('फिंगरप्रिंट सत्यापन रद्द रहा।');
  });
});

// HINT: 5 अलग-अलग वाक्यों में बॉस की आवाज़ रिकॉर्ड करना (पूरा होते ही लॉक हो जाएगा)
document.getElementById('record-boss-btn').addEventListener('click', function () {
  if (!isVoiceUnlocked || !VinayNative) return;
  var btn = document.getElementById('record-boss-btn');
  var statusEl = document.getElementById('boss-voice-status');
  btn.disabled = true;
  var stepToRecord = currentSampleStep + 1;
  statusEl.textContent = 'सैंपल ' + stepToRecord + '/5 रिकॉर्ड हो रहा है... बोलिए!';

  VinayNative.recordBossSampleStep({ step: stepToRecord }).then(function (res) {
    if (res && res.saved) {
      currentSampleStep++;
      if (currentSampleStep >= 5) {
        localStorage.setItem('vinay_boss_voice_saved', 'true');
        refreshBossEnrollmentUI(true);
      } else {
        refreshBossEnrollmentUI(false);
      }
    }
  }).catch(function () {
    btn.disabled = false;
    statusEl.textContent = 'माइक अनुमति ज़रूरी है।';
  });
});

var resetBtn = document.getElementById('reset-boss-btn');
if (resetBtn) {
  resetBtn.addEventListener('click', function () {
    if (!isVoiceUnlocked || !VinayNative) return;
    VinayNative.resetBossVoice().then(function () {
      localStorage.removeItem('vinay_boss_voice_saved');
      currentSampleStep = 0;
      refreshBossEnrollmentUI(false);
      speakText('पुरानी आवाज़ हटा दी गई है। अब नए 5 सैंपल रिकॉर्ड करें।');
    });
  });
}

document.getElementById('btn-test-chameleon').addEventListener('click', function () {
  document.getElementById('chameleon-modal').classList.remove('hidden');
  speakText('Technical Error 504. निजी फ़ाइलें उपलब्ध नहीं हैं।');
});
document.getElementById('close-chameleon-btn').addEventListener('click', function () {
  document.getElementById('chameleon-modal').classList.add('hidden');
});

function renderVoices() {
  var list = document.getElementById('voice-list');
  var guests = JSON.parse(localStorage.getItem('vinay_guests') || '[]');
  list.innerHTML = '<li><strong>Boss (Primary)</strong> — 100% एक्सेस</li>';
  for (var i = 0; i < guests.length; i++) {
    var li = document.createElement('li');
    li.innerHTML = '<strong>' + guests[i].name + '</strong> — ' + guests[i].limit;
    list.appendChild(li);
  }
}

document.getElementById('add-guest-btn').addEventListener('click', function () {
  if (!isVoiceUnlocked) return;
  var name = document.getElementById('guest-name-input').value.trim();
  var limit = document.getElementById('guest-limit-select').value;
  if (!name) return speakText('कृपया नाम लिखें');
  var guests = JSON.parse(localStorage.getItem('vinay_guests') || '[]');
  guests.push({ name: name, limit: limit });
  localStorage.setItem('vinay_guests', JSON.stringify(guests));
  document.getElementById('guest-name-input').value = '';
  renderVoices();
  speakText(name + ' की आवाज़ जोड़ दी गई है।');
});

function renderMemory() {
  var fav = localStorage.getItem('vinay_fav_song');
  document.getElementById('perm-memory-list').innerHTML =
    '<li>स्थायी याद: ' + (fav || 'अभी सेव नहीं है') + '</li>';

  var now = Date.now();
  var raw = JSON.parse(localStorage.getItem('vinay_temp_memory') || '[]');
  var tempNotes = [];
  for (var i = 0; i < raw.length; i++) {
    if (raw[i].expiresAt > now) tempNotes.push(raw[i]);
  }
  localStorage.setItem('vinay_temp_memory', JSON.stringify(tempNotes));
  var tempList = document.getElementById('temp-memory-list');
  tempList.innerHTML = tempNotes.length ? '' : '<li>कोई सक्रिय 24-घंटे नोट नहीं</li>';
  for (var j = 0; j < tempNotes.length; j++) {
    var li = document.createElement('li');
    li.textContent = tempNotes[j].text + ' (24 घंटे)';
    tempList.appendChild(li);
  }
}

document.getElementById('save-perm-btn').addEventListener('click', function () {
  var val = document.getElementById('fav-song-input').value.trim();
  if (!val) return;
  localStorage.setItem('vinay_fav_song', val);
  if (VinayNative) VinayNative.syncFavoriteSong({ song: val });
  document.getElementById('fav-song-input').value = '';
  renderMemory();
  speakText('यह बात हमेशा के लिए याद रख ली गई है।');
});

document.getElementById('save-temp-btn').addEventListener('click', function () {
  var val = document.getElementById('temp-note-input').value.trim();
  if (!val) return;
  var tempNotes = JSON.parse(localStorage.getItem('vinay_temp_memory') || '[]');
  tempNotes.push({ text: val, expiresAt: Date.now() + 24 * 60 * 60 * 1000 });
  localStorage.setItem('vinay_temp_memory', JSON.stringify(tempNotes));
  document.getElementById('temp-note-input').value = '';
  renderMemory();
  speakText('यह बात 24 घंटे के लिए याद रख ली गई है।');
});

document.getElementById('btn-enable-overlay').addEventListener('click', function () {
  if (VinayNative && VinayNative.enableBatteryOverlay) VinayNative.enableBatteryOverlay();
});
document.getElementById('btn-enable-acc').addEventListener('click', function () {
  if (VinayNative && VinayNative.openAccessibility) VinayNative.openAccessibility();
});
document.getElementById('btn-panel-status').addEventListener('click', function () {
  if (VinayNative) VinayNative.checkAndOpenInternetPanel();
});
document.getElementById('pick-folder-btn').addEventListener('click', function () {
  if (VinayNative) {
    VinayNative.pickResearchFolder().then(function (res) {
      if (res && res.uri) {
        document.getElementById('saf-path').textContent = res.uri;
        speakText('रिसर्च फोल्डर सेट हो गया है।');
      }
    });
  }
});

refreshBossEnrollmentUI(localStorage.getItem('vinay_boss_voice_saved') === 'true');
renderVoices();
renderMemory();
