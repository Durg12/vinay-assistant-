// HINT: यह फाइल असली Android Kotlin ब्रिज (VinayAssistant) से जुड़कर बोलने, सुनने, रिकॉर्ड करने और सभी काम करती है

var VinayNative = (window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.VinayAssistant) ? window.Capacitor.Plugins.VinayAssistant : null;
var isVoiceUnlocked = false;

// HINT: अब बोलने के लिए असली Android Google TTS का उपयोग होता है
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

// HINT: ऐप खुलते ही जरूरी Android अनुमतियां मांगना और वॉइस रिज़ल्ट सुनना
if (VinayNative) {
  VinayNative.requestAllPermissions();
  VinayNative.addListener('voiceResult', function (data) {
    var micBtn = document.getElementById('mic-btn');
    var statusText = document.getElementById('status-text');
    micBtn.classList.remove('listening');
    if (data && data.text) {
      statusText.textContent = 'आपने कहा: "' + data.text + '"';
      addRecentLog('कमांड: ' + data.text);
    } else {
      statusText.textContent = 'आवाज़ साफ़ नहीं मिली, फिर से दबाकर बोलें';
    }
  });
}

function addRecentLog(msg) {
  var list = document.getElementById('recent-list');
  var li = document.createElement('li');
  li.textContent = msg;
  list.insertBefore(li, list.firstChild);
  if (list.children.length > 5) list.removeChild(list.lastElementChild);
}

// HINT: नीचे के 4 टैब बदलने का कोड
var navBtns = document.querySelectorAll('.nav-btn');
for (var k = 0; k < navBtns.length; k++) {
  navBtns[k].addEventListener('click', function () {
    var allBtns = document.querySelectorAll('.nav-btn');
    var allPanels = document.querySelectorAll('.tab-panel');
    for (var m = 0; m < allBtns.length; m++) allBtns[m].classList.remove('active');
    for (var n = 0; n < allPanels.length; n++) allPanels[n].classList.remove('active');
    this.classList.add('active');
    document.getElementById(this.getAttribute('data-tab')).classList.add('active');
  });
}

// HINT: माइक बटन दबाकर असली आवाज़ सुनना
var micBtn = document.getElementById('mic-btn');
var statusText = document.getElementById('status-text');
micBtn.addEventListener('click', function () {
  micBtn.classList.add('listening');
  statusText.textContent = 'बोलिए बॉस, मैं सुन रहा हूँ...';
  if (VinayNative) {
    VinayNative.startListening();
  } else {
    speakText('जी बॉस, बताइए क्या करना है?');
  }
});

// HINT: होम स्क्रीन के 4 क्विक टेस्ट बटन
document.getElementById('btn-test-voice').addEventListener('click', function () {
  var msg = 'नमस्ते बॉस, मैं विनय असिस्टेंट हूँ। मेरी आवाज़ अब पूरी तरह काम कर रही है।';
  speakText(msg);
  addRecentLog('आवाज़ टेस्ट: ' + msg);
});

document.getElementById('btn-test-song').addEventListener('click', function () {
  var fav = localStorage.getItem('vinay_fav_song') || 'Arijit Singh hits';
  speakText('Boss, मैंने यह गाना open कर दिया हूँ: ' + fav);
  addRecentLog('YouTube टेस्ट: ' + fav);
});

document.getElementById('btn-test-call').addEventListener('click', function () {
  var msg = 'सर, राहुल का phone आया है, क्या मैं फोन उठा दूँ?';
  speakText(msg);
  addRecentLog('कॉल अलर्ट: ' + msg);
});

document.getElementById('btn-test-read').addEventListener('click', function () {
  var glow = document.getElementById('screen-read-glow');
  glow.classList.remove('hidden');
  speakText('मैं इस पेज को पढ़ रहा हूँ। यहाँ बॉस वेरिफिकेशन और लोकल मेमोरी की जानकारी है।');
  setTimeout(function () { glow.classList.add('hidden'); }, 4500);
});

// HINT: फिंगरप्रिंट से वॉइस सेटिंग्स अनलॉक करना
document.getElementById('unlock-voice-btn').addEventListener('click', function () {
  function unlockUI() {
    isVoiceUnlocked = true;
    document.getElementById('boss-badge').textContent = 'Boss Verified';
    document.getElementById('lock-hint').textContent = 'अनलॉक सफल! अब आप आवाज़ रिकॉर्ड या जोड़ सकते हैं।';
    document.getElementById('voice-editor-box').classList.remove('locked-box');
    document.getElementById('guest-editor-box').classList.remove('locked-box');
    var ids = ['record-boss-btn', 'guest-name-input', 'guest-limit-select', 'add-guest-btn'];
    for (var i = 0; i < ids.length; i++) {
      document.getElementById(ids[i]).disabled = false;
    }
    speakText('फिंगरप्रिंट सत्यापन सफल। वॉइस सेटिंग्स अनलॉक हो गई हैं।');
  }

  if (VinayNative) {
    VinayNative.verifyFingerprint().then(function (res) {
      if (res && res.verified) unlockUI();
    });
  } else {
    unlockUI();
  }
});

// HINT: असली 5-सेकंड बॉस वॉइस रिकॉर्डिंग
document.getElementById('record-boss-btn').addEventListener('click', function () {
  if (!isVoiceUnlocked) return;
  var btn = document.getElementById('record-boss-btn');
  var statusEl = document.getElementById('boss-voice-status');
  btn.disabled = true;
  statusEl.textContent = 'रिकॉर्डिंग चालू है... 5 सेकंड बोलिए';

  if (VinayNative) {
    VinayNative.recordBossVoice().then(function (res) {
      btn.disabled = false;
      if (res && res.saved) {
        localStorage.setItem('vinay_boss_voice_saved', 'true');
        statusEl.textContent = 'स्थिति: बॉस वॉइस सैंपल फोन में सेव हो गया!';
      }
    }).catch(function () {
      btn.disabled = false;
      statusEl.textContent = 'रिकॉर्डिंग के लिए माइक अनुमति ज़रूरी है।';
    });
  }
});

// HINT: दूसरी आवाज़ (Guest) और उसकी कमांड लिमिट सेव करना
function renderVoices() {
  var list = document.getElementById('voice-list');
  var guests = JSON.parse(localStorage.getItem('vinay_guests') || '[]');
  list.innerHTML = '<li><strong>Boss (Primary)</strong> — सभी कमांड मान्य</li>';
  for (var i = 0; i < guests.length; i++) {
    var li = document.createElement('li');
    li.innerHTML = '<strong>' + guests[i].name + '</strong> — ' + guests[i].limit;
    list.appendChild(li);
  }
}

document.getElementById('add-guest-btn').addEventListener('click', function () {
  var name = document.getElementById('guest-name-input').value.trim();
  var limit = document.getElementById('guest-limit-select').value;
  if (!name) {
    speakText('कृपया नाम लिखें');
    return;
  }
  var guests = JSON.parse(localStorage.getItem('vinay_guests') || '[]');
  guests.push({ name: name, limit: limit });
  localStorage.setItem('vinay_guests', JSON.stringify(guests));
  document.getElementById('guest-name-input').value = '';
  renderVoices();
  speakText(name + ' की आवाज़ लिमिट के साथ जोड़ दी गई है।');
});

// HINT: स्थायी और 24-घंटे की अस्थायी मेमोरी
function renderMemory() {
  var fav = localStorage.getItem('vinay_fav_song');
  document.getElementById('perm-memory-list').innerHTML =
    '<li>मनपसंद गाना: ' + (fav || 'अभी सेव नहीं है') + '</li>';

  var now = Date.now();
  var raw = JSON.parse(localStorage.getItem('vinay_temp_memory') || '[]');
  var tempNotes = [];
  for (var i = 0; i < raw.length; i++) {
    if (raw[i].expiresAt > now) tempNotes.push(raw[i]);
  }
  localStorage.setItem('vinay_temp_memory', JSON.stringify(tempNotes));

  var tempList = document.getElementById('temp-memory-list');
  tempList.innerHTML = tempNotes.length ? '' : '<li>कोई सक्रिय अस्थायी नोट नहीं</li>';
  for (var j = 0; j < tempNotes.length; j++) {
    var li = document.createElement('li');
    li.textContent = tempNotes[j].text + ' (24 घंटे के लिए सेव)';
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
  speakText('मनपसंद गाना स्थायी मेमोरी में सेव हो गया।');
});

document.getElementById('save-temp-btn').addEventListener('click', function () {
  var val = document.getElementById('temp-note-input').value.trim();
  if (!val) return;
  var tempNotes = JSON.parse(localStorage.getItem('vinay_temp_memory') || '[]');
  tempNotes.push({ text: val, expiresAt: Date.now() + 24 * 60 * 60 * 1000 });
  localStorage.setItem('vinay_temp_memory', JSON.stringify(tempNotes));
  document.getElementById('temp-note-input').value = '';
  renderMemory();
  speakText('अस्थायी नोट 24 घंटे के लिए सेव हो गया।');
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

if (localStorage.getItem('vinay_boss_voice_saved') === 'true') {
  document.getElementById('boss-voice-status').textContent = 'स्थिति: बॉस वॉइस सैंपल सेव है';
}
renderVoices();
renderMemory();
