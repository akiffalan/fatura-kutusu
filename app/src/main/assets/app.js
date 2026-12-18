(function(){
"use strict";
var MONTHS=["Ocak","Şubat","Mart","Nisan","Mayıs","Haziran","Temmuz","Ağustos","Eylül","Ekim","Kasım","Aralık"];
var PRESETS=[
 {name:"Doğalgaz",kw:["dogalgaz","dogal gaz","baskentgaz","baskentdogalgaz","igdas","izgaz","gazdas","enerya","aksa dogalgaz"]},
 {name:"Elektrik",kw:["elektrik","enerjisa","ck enerji","ckenerji","gediz","aydem","baskent elektrik"]},
 {name:"Su",kw:["aski","iski","izsu","buski","su faturasi","su ve kanalizasyon"]},
 {name:"Telefon",kw:["turkcell","vodafone","turk telekom mobil","gsm","pttcell","bimcell","cep telefonu"]},
 {name:"İnternet",kw:["superonline","turknet","ttnet","turk telekom","millenicom","kablonet","turksat","internet faturasi"]}
];
var N=window.Native||null;
var $=function(id){return document.getElementById(id)};
function esc(s){return String(s==null?"":s).replace(/[&<>"']/g,function(c){return {"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]})}
function norm(s){return String(s||"").toLocaleLowerCase("tr").replace(/ç/g,"c").replace(/ğ/g,"g").replace(/ı/g,"i").replace(/ö/g,"o").replace(/ş/g,"s").replace(/ü/g,"u").replace(/â/g,"a").replace(/î/g,"i")}
function hasWord(text,kw){kw=norm(kw).trim();if(!kw)return false;var i=-1;while((i=text.indexOf(kw,i+1))!==-1){var a=i===0?"":text[i-1],b=text[i+kw.length]||"";if(!/[a-z0-9]/.test(a)&&!/[a-z0-9]/.test(b))return true}return false}
function uid(){return "t"+Math.random().toString(36).slice(2,9)}
function lsGet(k){try{var v=localStorage.getItem(k);return v?JSON.parse(v):null}catch(e){return null}}
function lsSet(k,v){try{localStorage.setItem(k,JSON.stringify(v))}catch(e){}}

var cfg={onboarded:false,types:[],accountant:"",onlySenders:[],rules:{},hidden:[],fwd:{},sent:{}};
var now=new Date();
var ym={y:now.getFullYear(),m:now.getMonth()};
var items=[], accounts=[];
var scanning=false, scanSeq=0, lastScan=null;

function saveCfg(){lsSet("fk_cfg",cfg);if(N)N.setConfig(JSON.stringify({onboarded:cfg.onboarded,types:cfg.types,rules:cfg.rules,onlySenders:cfg.onlySenders,hidden:cfg.hidden}))}
function ymKey(){return ym.y+"-"+String(ym.m+1).padStart(2,"0")}
function monthLabel(){return MONTHS[ym.m]+" "+ym.y}
function loadAccounts(){try{accounts=N?JSON.parse(N.accounts()):[]}catch(e){accounts=[]}}

/* ---------- uygulama köprüsü ---------- */
var pend={},rseq=0;
window.onNative=function(id,status,text){
  var p=pend[id];if(!p)return;delete pend[id];
  var j=null;try{j=text?JSON.parse(text):null}catch(e){}
  if(status>=200&&status<300)p.res(j);else p.rej({message:(j&&j.message)||""});
};
function call(fn,a,b){
  return new Promise(function(res,rej){
    if(!N){rej({message:"Bu işlem yalnızca Android uygulamasında çalışır."});return}
    var id="r"+(++rseq);pend[id]={res:res,rej:rej};
    if(b===undefined)N[fn](id,a);else N[fn](id,a,b);
  });
}
function errText(e){return "İşlem tamamlanamadı"+(e&&e.message?": "+e.message:".")}
function provOf(email){
  var d=(String(email).split("@")[1]||"").toLowerCase();
  if(/^(gmail|googlemail)\.com$/.test(d))return {p:"google",name:"Gmail"};
  if(/^(outlook|hotmail|live|msn|windowslive)\./.test(d))return {p:"ms",name:"Outlook"};
  if(/^(icloud|me|mac)\.com$/.test(d))return {p:"imap",name:"iCloud",ih:"imap.mail.me.com",sh:"smtp.mail.me.com",sp:587,ssl:false};
  if(/^(yahoo|ymail|rocketmail)\./.test(d))return {p:"imap",name:"Yahoo",ih:"imap.mail.yahoo.com",sh:"smtp.mail.yahoo.com",sp:465,ssl:true};
  if(/^yandex\./.test(d))return {p:"imap",name:"Yandex",ih:"imap.yandex.com",sh:"smtp.yandex.com",sp:465,ssl:true};
  return {p:"imap",name:"Diğer",custom:true};
}
var PROV_NAME={google:"Gmail",ms:"Outlook",imap:"Uygulama şifresi"};

/* ---------- sınıflandırma ---------- */
function looksInvoice(it){return /fatura|e-arsiv|earsiv|e-invoice|invoice|borc bildirim/.test(norm(it.subject))}
function classify(it){
  var s=(it.sender||"").toLowerCase();
  if(cfg.rules[s])return cfg.rules[s];
  var text=norm((it.sender||"")+" "+(it.senderName||"")+" "+(it.subject||""));
  var body=norm(it.summary||"");
  for(var i=0;i<cfg.types.length;i++){var t=cfg.types[i];
    for(var j=0;j<t.kw.length;j++){if(hasWord(text,t.kw[j])||(looksInvoice(it)&&hasWord(body,t.kw[j])))return t.id}}
  return looksInvoice(it)?"other":"skip";
}
function amountOf(it){var m=/(\d{1,3}(?:\.\d{3})*,\d{2})\s*(?:TL|₺)/.exec(it.summary||"");return m?m[1]+" TL":""}
function dateOf(it){var d=new Date(it.receivedDateTime);return isNaN(d)?"":d.getDate()+" "+MONTHS[d.getMonth()]}
function inMonth(it){var d=new Date(it.receivedDateTime);return d.getFullYear()===ym.y&&d.getMonth()===ym.m}

/* ---------- çizim ---------- */
function invHtml(it,other){
  var done=!!cfg.fwd[it.id];
  var link=(it.webLink&&it.webLink.indexOf("https://")===0)?'<a href="'+esc(it.webLink)+'">Mailde aç</a>':"";
  var h='<div class="inv'+(done?" done":"")+'" data-id="'+esc(it.id)+'"><div class="top"><span class="who">'+esc(it.senderName||it.sender||"Bilinmeyen gönderen")+'</span><span class="amt">'+esc(amountOf(it))+'</span></div>'
   +'<div class="sub small muted">'+esc(dateOf(it))+(it.hasAttachments?" · ekli dosya var":"")+" · "+esc(it.subject||"")+'</div><div class="acts">'+link;
  if(other){
    h+='<select data-act="assign" aria-label="Türe ata"><option value="">Türe ata…</option>'+cfg.types.map(function(t){return '<option value="'+esc(t.id)+'">'+esc(t.name)+'</option>'}).join("")+'</select><button type="button" data-act="ignore">Bu göndereni yoksay</button>';
  }else{
    h+='<label><input type="checkbox" data-act="fwd"'+(done?" checked":"")+'> İletildi</label><button type="button" data-act="hide">Kaldır</button>';
  }
  return h+'</div></div>';
}
function monthInvoices(){
  var by={},other=[];cfg.types.forEach(function(t){by[t.id]=[]});
  items.filter(inMonth).forEach(function(it){
    if(cfg.hidden.indexOf(it.id)!==-1)return;
    var c=classify(it);
    if(by[c])by[c].push(it);else if(c==="other")other.push(it);
  });
  var srt=function(a,b){return new Date(b.receivedDateTime)-new Date(a.receivedDateTime)};
  for(var k in by)by[k].sort(srt);other.sort(srt);
  return {by:by,other:other};
}
function render(){
  $("monthName").textContent=monthLabel();
  var g=monthInvoices(),found=0;
  $("types").innerHTML=cfg.types.map(function(t){
    var list=g.by[t.id]||[];if(list.length)found++;
    return '<section class="type"><div class="head"><h3>'+esc(t.name)+'</h3><span class="pill '+(list.length?"ok":"miss")+'">'+(list.length?list.length+" fatura":(scanning?"Aranıyor":"Henüz yok"))+'</span></div>'+list.map(function(it){return invHtml(it,false)}).join("")+'</section>';
  }).join("");
  $("otherBox").hidden=!g.other.length;
  $("otherSum").textContent="Diğer fatura mailleri ("+g.other.length+")";
  $("otherList").innerHTML=g.other.map(function(it){return invHtml(it,true)}).join("");
  if(!cfg.types.length)$("summary").textContent="Henüz fatura türü seçmedin";
  else if(!accounts.length)$("summary").textContent="Mail hesabı ekli değil";
  else if(scanning&&!items.length)$("summary").textContent="Mailler taranıyor…";
  else $("summary").textContent=cfg.types.length+" türden "+found+" tanesi geldi";
  $("scanInfo").textContent=!accounts.length?"Ayarlar'dan mail hesabını ekle.":scanning?"Mailler taranıyor…":(lastScan?"Son tarama: "+new Date(lastScan).toLocaleString("tr-TR",{day:"numeric",month:"long",hour:"2-digit",minute:"2-digit"}):"Henüz taranmadı.");
  $("rescan").disabled=scanning||!accounts.length;
  var s=cfg.sent[ymKey()];
  $("sentInfo").textContent=s?"Bu ay "+new Date(s.at).toLocaleDateString("tr-TR",{day:"numeric",month:"long"})+" tarihinde "+s.to+" adresine gönderildi.":"";
}
function notice(msg){var n=$("notice");n.hidden=!msg;n.textContent=msg||""}

/* ---------- tarama ---------- */
async function scan(){
  if(!accounts.length||scanning)return;
  var seq=++scanSeq,key=ymKey();
  scanning=true;notice("");render();
  var r=null,err=null;
  try{r=await call("scan",ym.y,ym.m)}catch(e){err=e}
  if(seq!==scanSeq)return;
  scanning=false;
  var errs=r&&r.errors||[];
  var etxt=errs.map(function(x){return x.email+": "+x.message}).join(" · ");
  if(err)notice(errText(err));
  else if(!r.any)notice("Mailler okunamadı. "+etxt);
  else{
    if(errs.length)notice("Bazı hesaplar okunamadı. "+etxt);
    items=r.items||[];lastScan=Date.now();lsSet("fk_m_"+key,{at:lastScan,items:items});
  }
  render();
}
function loadMonth(){
  scanSeq++;scanning=false;
  var c=lsGet("fk_m_"+ymKey()),bg=null;
  try{bg=N?JSON.parse(N.bgCache(ymKey())||"null"):null}catch(e){}
  if(bg&&(!c||bg.at>c.at))c=bg;
  items=c&&c.items||[];lastScan=c&&c.at||null;
  render();
  if(cfg.onboarded&&accounts.length)scan();
}

/* ---------- liste eylemleri ---------- */
function findItem(el){var w=el.closest(".inv");if(!w)return null;var id=w.getAttribute("data-id");return items.filter(function(i){return i.id===id})[0]||null}
document.addEventListener("click",function(e){
  var b=e.target.closest("[data-act]");if(!b||b.tagName==="SELECT"||b.tagName==="INPUT")return;
  var it=findItem(b);if(!it)return;
  if(b.dataset.act==="hide"){cfg.hidden.push(it.id);saveCfg();render()}
  if(b.dataset.act==="ignore"&&it.sender){cfg.rules[it.sender.toLowerCase()]="skip";saveCfg();render()}
});
document.addEventListener("change",function(e){
  var b=e.target.closest("[data-act]");if(!b)return;var it=findItem(b);if(!it)return;
  if(b.dataset.act==="fwd"){if(b.checked)cfg.fwd[it.id]=1;else delete cfg.fwd[it.id];saveCfg();render()}
  if(b.dataset.act==="assign"&&b.value&&it.sender){cfg.rules[it.sender.toLowerCase()]=b.value;saveCfg();render()}
});
$("prevM").onclick=function(){ym.m--;if(ym.m<0){ym.m=11;ym.y--}loadMonth()};
$("nextM").onclick=function(){ym.m++;if(ym.m>11){ym.m=0;ym.y++}loadMonth()};
$("rescan").onclick=function(){scan()};

/* ---------- hesap ekleme ---------- */
var pending=[],queue=[],accMode="connect";
function splitList(v){return String(v||"").split(",").map(function(x){return x.trim()}).filter(Boolean)}
function drawAccHint(){
  var e=$("accEmail").value.trim(),pr=provOf(e),ok=/.+@.+\..+/.test(e);
  $("accPwBox").hidden=!(ok&&pr.p==="imap");
  $("accSrvBox").style.display=(ok&&pr.custom)?"flex":"none";
  $("accHint").textContent=!ok?"Adresi yazınca nasıl bağlanacağını söylerim.":pr.p==="google"?"Gmail: Google'ın izin ekranı açılır.":pr.p==="ms"?"Outlook: Microsoft'un izin ekranı açılır.":pr.custom?"Bu sağlayıcıyı tanımıyorum; uygulama şifresi ve sunucu adresleri gerekir.":pr.name+": hesabının güvenlik ayarlarından bir uygulama şifresi üretip gir.";
}
$("accEmail").addEventListener("input",drawAccHint);
function openAcc(mode){accMode=mode;$("accForm").reset();drawAccHint();$("accDlg").showModal()}
$("accCancel").onclick=function(){$("accDlg").close()};
$("accForm").addEventListener("submit",function(e){
  e.preventDefault();
  var email=$("accEmail").value.trim(),pr=provOf(email),a={email:email,p:pr.p};
  if(pr.p==="imap"){
    a.password=$("accPw").value;
    a.imapHost=pr.custom?$("accImap").value.trim():pr.ih;
    a.smtpHost=pr.custom?$("accSmtp").value.trim():pr.sh;
    a.smtpPort=pr.custom?587:pr.sp;a.smtpSsl=pr.custom?false:pr.ssl;
    if(!a.password||!a.imapHost||!a.smtpHost){$("accHint").textContent="Uygulama şifresi ve sunucu adresleri boş olamaz.";return}
  }
  $("accDlg").close();
  if(accMode==="pending"){pending=pending.filter(function(x){return x.email.toLowerCase()!==email.toLowerCase()});pending.push(a);drawPending()}
  else{queue=[a];nextInQueue()}
});
/* Sıradaki hesabın izin ekranını açar; sonuç window.onAccountsChanged ile gelir. */
function nextInQueue(){
  var a=queue[0];if(!a)return false;
  if(!N){queue=[];notice("Hesap ekleme yalnızca Android uygulamasında çalışır.");return false}
  if(a.p==="google")N.addGoogle(a.email);
  else if(a.p==="ms"){
    var r=N.addMs(a.email);
    if(r!=="ok"){queue.shift();notice(r==="noclient"?"Outlook hesapları için uygulamanın Microsoft kaydı henüz yapılmamış ("+a.email+").":"Microsoft giriş sayfası açılamadı.");return nextInQueue()}
  }else N.addImap(JSON.stringify({email:a.email,password:a.password,imapHost:a.imapHost,imapPort:993,smtpHost:a.smtpHost,smtpPort:a.smtpPort,smtpSsl:a.smtpSsl}));
  notice(a.email+" bağlanıyor…");
  return true;
}
var queueErrors=[];
window.onAccountsChanged=function(msg){
  loadAccounts();
  if(queue.length){
    var a=queue.shift();if(msg)queueErrors.push(a.email+": "+msg);
    if(nextInQueue())return;
  }else if(msg)queueErrors.push(msg);
  notice(queueErrors.join(" · "));queueErrors=[];
  if($("settingsDlg").open)drawAccounts();
  loadMonth();
};

/* ---------- ilk kurulum ---------- */
var setupSel=[];
function showStep(n){[1,2,3].forEach(function(i){$("step"+i).hidden=i!==n})}
function drawPending(){
  $("pendList").innerHTML=pending.map(function(a,i){return '<div class="row" style="align-items:center;justify-content:space-between"><span style="overflow-wrap:anywhere">'+esc(a.email)+' <span class="muted small">· '+esc(provOf(a.email).name)+'</span></span><button type="button" class="btn" data-pi="'+i+'">Kaldır</button></div>'}).join("")||'<p class="muted small" style="margin:0">Henüz adres eklemedin.</p>';
}
function drawSetup(){$("setupChips").innerHTML=setupSel.map(function(t,i){return '<button type="button" class="chip" data-i="'+i+'" aria-pressed="'+(t.on?"true":"false")+'">'+esc(t.name)+'</button>'}).join("")}
function openSetup(){pending=[];setupSel=PRESETS.map(function(p){return {name:p.name,kw:p.kw.slice(),on:true}});drawPending();drawSetup();showStep(1);$("setupDlg").showModal()}
$("pendAdd").onclick=function(){openAcc("pending")};
$("pendList").onclick=function(e){var b=e.target.closest("[data-pi]");if(!b)return;pending.splice(+b.dataset.pi,1);drawPending()};
$("toStep2").onclick=function(){if(!pending.length){openAcc("pending");return}showStep(2)};
$("backStep1").onclick=function(){showStep(1)};
$("toStep3").onclick=function(){addSetup();showStep(3)};
$("backStep2").onclick=function(){showStep(2)};
$("setupChips").onclick=function(e){var c=e.target.closest(".chip");if(!c)return;var t=setupSel[+c.dataset.i];t.on=!t.on;drawSetup()};
function addSetup(){var v=$("setupNew").value.trim();if(!v)return;setupSel.push({name:v,kw:[norm(v)],on:true,custom:true});$("setupNew").value="";drawSetup()}
$("setupAdd").onclick=addSetup;
$("setupNew").addEventListener("keydown",function(e){if(e.key==="Enter"){e.preventDefault();addSetup()}});
$("setupForm").addEventListener("submit",function(e){
  e.preventDefault();
  cfg.types=setupSel.filter(function(t){return t.on}).map(function(t){return {id:uid(),name:t.name,kw:t.kw,custom:!!t.custom}});
  cfg.accountant=$("setupAcc").value.trim();cfg.onlySenders=splitList($("setupOnly").value);cfg.onboarded=true;saveCfg();
  $("setupDlg").close();render();
  if(N)N.askNotify();
  queue=pending.slice();pending=[];
  if(!nextInQueue())loadMonth();
});

/* ---------- ayarlar ---------- */
var draftTypes=[];
function drawTypeRows(){
  $("typeRows").innerHTML=draftTypes.map(function(t,i){return '<div class="trow"><div class="field"><input type="text" id="tn'+i+'" value="'+esc(t.name)+'" aria-label="Tür adı"><input type="text" id="tk'+i+'" value="'+esc(t.kw.join(", "))+'" aria-label="Anahtar kelimeler" placeholder="anahtar kelimeler"></div><button type="button" class="btn" data-del="'+i+'">Sil</button></div>'}).join("")||'<p class="muted small" style="margin:0">Henüz tür yok.</p>';
}
function readTypeRows(){draftTypes.forEach(function(t,i){var n=$("tn"+i),k=$("tk"+i);if(n)t.name=n.value.trim()||t.name;if(k)t.kw=k.value.split(",").map(function(s){return norm(s).trim()}).filter(Boolean)})}
function drawAccounts(){
  $("accList").innerHTML=accounts.map(function(a){return '<div class="row" style="align-items:center;justify-content:space-between"><span style="overflow-wrap:anywhere">'+esc(a.email)+' <span class="muted small">· '+esc(PROV_NAME[a.provider]||"")+'</span></span><button type="button" class="btn" data-rm="'+esc(a.id)+'">Kaldır</button></div>'}).join("")||'<p class="muted small" style="margin:0">Henüz hesap eklenmedi.</p>';
}
function openSettings(){
  draftTypes=JSON.parse(JSON.stringify(cfg.types));$("setAcc").value=cfg.accountant||"";
  $("setOnly").value=(cfg.onlySenders||[]).join(", ");
  $("cidBox").hidden=!N||N.msClientBuiltIn();
  $("setCid").value=N?N.getClientId():"";
  drawTypeRows();drawAccounts();
  if(!$("settingsDlg").open)$("settingsDlg").showModal();
}
$("openSettings").onclick=openSettings;
$("accList").onclick=function(e){var b=e.target.closest("[data-rm]");if(b&&N)N.removeAccount(b.dataset.rm)};
$("accAdd").onclick=function(){if(N&&!$("cidBox").hidden)N.setClientId($("setCid").value.trim());openAcc("connect")};
$("typeRows").onclick=function(e){var b=e.target.closest("[data-del]");if(!b)return;readTypeRows();draftTypes.splice(+b.dataset.del,1);drawTypeRows()};
function addType(){var v=$("setNew").value.trim();if(!v)return;readTypeRows();var p=PRESETS.filter(function(x){return norm(x.name)===norm(v)})[0];draftTypes.push(p?{id:uid(),name:p.name,kw:p.kw.slice()}:{id:uid(),name:v,kw:[norm(v)],custom:true});$("setNew").value="";drawTypeRows()}
$("setAdd").onclick=addType;
$("setNew").addEventListener("keydown",function(e){if(e.key==="Enter"){e.preventDefault();addType()}});
$("setCancel").onclick=function(){$("settingsDlg").close()};
$("settingsForm").addEventListener("submit",function(e){
  e.preventDefault();addType();readTypeRows();
  cfg.types=draftTypes;cfg.accountant=$("setAcc").value.trim();cfg.onlySenders=splitList($("setOnly").value);cfg.onboarded=true;saveCfg();
  if(N&&!$("cidBox").hidden)N.setClientId($("setCid").value.trim());
  $("settingsDlg").close();loadMonth();
});

/* ---------- muhasebeciye gönder ---------- */
var sendBusy=false,sendDone=false;
function sendRows(){var g=monthInvoices(),rows=[];cfg.types.forEach(function(t){(g.by[t.id]||[]).forEach(function(it){rows.push({type:t.name,it:it})})});return rows}
$("openSend").onclick=function(){
  var rows=sendRows();sendDone=false;
  $("sendTitle").textContent=monthLabel()+" faturalarını gönder";
  $("sendTo").value=cfg.accountant||"";
  $("sendList").innerHTML=rows.map(function(r){return '<li><span>'+esc(r.type)+" · "+esc(r.it.senderName||r.it.sender||"")+'</span><span>'+esc(amountOf(r.it)||dateOf(r.it))+'</span></li>'}).join("")||'<li><span class="muted">Bu ay için listelenen fatura yok.</span></li>';
  var left=rows.filter(function(r){return !cfg.fwd[r.it.id]}).length;
  $("sendNote").textContent=rows.length?"Daha önce iletilmemiş "+left+" fatura maili ekleriyle birlikte iletilir, ardından tek bir özet maili gider. Mailler kendi mail hesabından gönderilir.":"";
  $("sendResult").textContent="";
  $("sendGo").disabled=!rows.length||!accounts.length;$("sendGo").hidden=false;
  $("sendDlg").showModal();
};
$("sendCancel").onclick=function(){if(!sendBusy)$("sendDlg").close()};
$("sendForm").addEventListener("submit",async function(e){
  e.preventDefault();if(sendBusy||sendDone||!accounts.length)return;
  var to=$("sendTo").value.trim(),rows=sendRows();if(!to||!rows.length)return;
  sendBusy=true;$("sendGo").disabled=true;$("sendCancel").disabled=true;
  var res=$("sendResult"),label=monthLabel();
  cfg.accountant=to;saveCfg();
  res.textContent="Faturalar iletiliyor, bu bir dakika sürebilir…";
  var html="<p>Merhaba,</p><p>"+esc(label)+" dönemine ait faturaların listesi aşağıda. Fatura mailleri ayrıca iletildi.</p><table border=\"1\" cellpadding=\"6\" style=\"border-collapse:collapse\"><tr><th>Tür</th><th>Gönderen</th><th>Tarih</th><th>Tutar</th><th>Konu</th></tr>"
    +rows.map(function(r){return "<tr><td>"+esc(r.type)+"</td><td>"+esc(r.it.senderName||r.it.sender||"")+"</td><td>"+esc(dateOf(r.it))+"</td><td>"+esc(amountOf(r.it))+"</td><td>"+esc(r.it.subject||"")+"</td></tr>"}).join("")+"</table>";
  var todo=rows.filter(function(r){return !cfg.fwd[r.it.id]}).map(function(r){return {id:r.it.id,acc:r.it.acc,subject:r.it.subject||"",comment:label+" "+r.type+" faturası"}});
  var out=null,err=null;
  try{out=await call("send",JSON.stringify({to:to,subject:label+" faturaları",html:html,items:todo}))}catch(x){err=x}
  sendBusy=false;$("sendCancel").disabled=false;
  if(err){$("sendGo").disabled=false;res.textContent=errText(err);return}
  (out.forwarded||[]).forEach(function(id){cfg.fwd[id]=1});
  var fail=out.failed||[];
  if(out.summary&&!fail.length){sendDone=true;cfg.sent[ymKey()]={at:Date.now(),to:to};$("sendGo").hidden=true}
  else{$("sendGo").disabled=false}
  saveCfg();
  var h=out.summary?"<p><strong>Özet maili gönderildi.</strong></p>":"<p><strong>Özet maili gönderilemedi.</strong> "+esc(out.summaryError||"")+"</p>";
  if(fail.length){h+="<p>Şu faturalar iletilemedi. Gönder'e tekrar basarsan yalnızca bunlar yeniden denenir, özet maili ise bir kez daha gider:</p><ul>"+fail.map(function(f){var r=rows.filter(function(x){return x.it.id===f.id})[0];return "<li>"+esc(r?r.type+" · "+(r.it.senderName||r.it.sender||""):"")+" ("+esc(f.message)+")</li>"}).join("")+"</ul>"}
  else if(out.summary){h+="<p>Tüm fatura mailleri iletildi.</p>"}
  res.innerHTML=h;render();
});

/* ---------- açılış ---------- */
var saved=lsGet("fk_cfg");
if(saved){for(var k in cfg){if(saved[k]!==undefined)cfg[k]=saved[k]}}
loadAccounts();
if(!N)notice("Bu sayfa Android uygulamasının içinde çalışır.");
if(N)saveCfg();
if(!cfg.onboarded){render();openSetup()}else{loadMonth()}
})();
