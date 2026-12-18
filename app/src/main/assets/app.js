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
var BASE_QUERIES=["fatura","arşiv","invoice"];
var SELECT="id,subject,from,receivedDateTime,bodyPreview,hasAttachments,webLink";
var N=window.Native||null;
var $=function(id){return document.getElementById(id)};
function esc(s){return String(s==null?"":s).replace(/[&<>"']/g,function(c){return {"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]})}
function norm(s){return String(s||"").toLocaleLowerCase("tr").replace(/ç/g,"c").replace(/ğ/g,"g").replace(/ı/g,"i").replace(/ö/g,"o").replace(/ş/g,"s").replace(/ü/g,"u").replace(/â/g,"a").replace(/î/g,"i")}
function hasWord(text,kw){kw=norm(kw).trim();if(!kw)return false;var i=-1;while((i=text.indexOf(kw,i+1))!==-1){var a=i===0?"":text[i-1],b=text[i+kw.length]||"";if(!/[a-z0-9]/.test(a)&&!/[a-z0-9]/.test(b))return true}return false}
function uid(){return "t"+Math.random().toString(36).slice(2,9)}
function lsGet(k){try{var v=localStorage.getItem(k);return v?JSON.parse(v):null}catch(e){return null}}
function lsSet(k,v){try{localStorage.setItem(k,JSON.stringify(v))}catch(e){}}

var cfg={onboarded:false,types:[],accountant:"",rules:{},hidden:[],fwd:{},sent:{}};
var now=new Date();
var ym={y:now.getFullYear(),m:now.getMonth()};
var items=[], accounts=[];
var scanning=false, scanSeq=0, lastScan=null;

function saveCfg(){lsSet("fk_cfg",cfg)}
function ymKey(){return ym.y+"-"+String(ym.m+1).padStart(2,"0")}
function monthLabel(){return MONTHS[ym.m]+" "+ym.y}
function loadAccounts(){try{accounts=N?JSON.parse(N.accounts()):[]}catch(e){accounts=[]}}

/* ---------- Microsoft Graph köprüsü ---------- */
var pend={},rseq=0;
window.onNative=function(id,status,text){
  var p=pend[id];if(!p)return;delete pend[id];
  var j=null;try{j=text?JSON.parse(text):null}catch(e){}
  if(status>=200&&status<300)p.res(j);
  else p.rej({status:status,message:(j&&j.error&&j.error.message)||""});
};
function graph(acc,method,url,body){
  return new Promise(function(res,rej){
    if(!N){rej({status:0,message:""});return}
    var id="r"+(++rseq);pend[id]={res:res,rej:rej};
    N.graph(id,acc,method,url,body?JSON.stringify(body):"");
  });
}
function errText(e){
  var s=e&&e.status;
  if(s===401)return "Outlook oturumunun süresi dolmuş. Ayarlar'dan hesabı kaldırıp yeniden ekle.";
  if(s===403)return "Bu hesap için mail izni verilmemiş. Hesabı kaldırıp yeniden ekle ve izinleri onayla.";
  if(s===-1)return "İnternet bağlantısı kurulamadı. Bağlantını kontrol edip Yenile'ye bas.";
  if(s===429||s>=500)return "Outlook şu an yanıt vermiyor. Biraz sonra tekrar dene.";
  return "İşlem tamamlanamadı"+(e&&e.message?": "+e.message:".");
}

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
  var link=(it.webLink&&it.webLink.indexOf("https://")===0)?'<a href="'+esc(it.webLink)+'">Outlook\'ta aç</a>':"";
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
  $("scanInfo").textContent=!accounts.length?"Ayarlar'dan Outlook hesabını ekle.":scanning?"Outlook taranıyor…":(lastScan?"Son tarama: "+new Date(lastScan).toLocaleString("tr-TR",{day:"numeric",month:"long",hour:"2-digit",minute:"2-digit"}):"Henüz taranmadı.");
  $("rescan").disabled=scanning||!accounts.length;
  var s=cfg.sent[ymKey()];
  $("sentInfo").textContent=s?"Bu ay "+new Date(s.at).toLocaleDateString("tr-TR",{day:"numeric",month:"long"})+" tarihinde "+s.to+" adresine gönderildi.":"";
}
function notice(msg){var n=$("notice");n.hidden=!msg;n.textContent=msg||""}

/* ---------- tarama ---------- */
function iso(d){return d.getFullYear()+"-"+String(d.getMonth()+1).padStart(2,"0")+"-"+String(d.getDate()).padStart(2,"0")}
async function scan(){
  if(!accounts.length||scanning)return;
  var seq=++scanSeq,key=ymKey(),y=ym.y,m=ym.m;
  scanning=true;notice("");render();
  var after=iso(new Date(y,m,0)),before=iso(new Date(y,m+1,2));
  var queries=BASE_QUERIES.slice();
  cfg.types.forEach(function(t){if(t.custom)t.kw.forEach(function(k){if(k&&queries.indexOf(k)===-1)queries.push(k)})});
  var map={},failed=null;
  outer:
  for(var a=0;a<accounts.length;a++){
    for(var q=0;q<queries.length;q++){
      if(seq!==scanSeq)return;
      try{
        var kql='"('+queries[q].replace(/["()]/g," ")+') AND received>='+after+' AND received<='+before+'"';
        var url="/me/messages?$search="+encodeURIComponent(kql)+"&$top=25&$select="+SELECT,page=0;
        while(url&&page<4){
          var r=await graph(accounts[a].id,"GET",url);
          (r&&r.value||[]).forEach(function(o){
            var f=o.from&&o.from.emailAddress||{};
            map[o.id]={id:o.id,acc:accounts[a].id,subject:o.subject,sender:f.address||"",senderName:f.name&&f.name!==f.address?f.name:"",receivedDateTime:o.receivedDateTime,summary:o.bodyPreview,hasAttachments:!!o.hasAttachments,webLink:o.webLink};
          });
          url=r&&r["@odata.nextLink"]||null;page++;
        }
      }catch(e){failed=e;if(e.status===401||e.status===-1||e.status===403)continue outer}
    }
  }
  if(seq!==scanSeq)return;
  scanning=false;
  var got=Object.keys(map).map(function(k){return map[k]});
  if(failed&&!got.length)notice(errText(failed));
  else{
    if(failed)notice("Taramanın bir kısmı tamamlanamadı; liste eksik olabilir. "+errText(failed));
    items=got;lastScan=Date.now();lsSet("fk_m_"+key,{at:lastScan,items:got});
  }
  render();
}
function loadMonth(){
  scanSeq++;scanning=false;
  var c=lsGet("fk_m_"+ymKey());items=c&&c.items||[];lastScan=c&&c.at||null;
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

/* ---------- ilk kurulum ---------- */
var setupSel=[];
function drawSetup(){$("setupChips").innerHTML=setupSel.map(function(t,i){return '<button type="button" class="chip" data-i="'+i+'" aria-pressed="'+(t.on?"true":"false")+'">'+esc(t.name)+'</button>'}).join("")}
function openSetup(){setupSel=PRESETS.map(function(p){return {name:p.name,kw:p.kw.slice(),on:true}});drawSetup();$("setupDlg").showModal()}
$("setupChips").onclick=function(e){var c=e.target.closest(".chip");if(!c)return;var t=setupSel[+c.dataset.i];t.on=!t.on;drawSetup()};
function addSetup(){var v=$("setupNew").value.trim();if(!v)return;setupSel.push({name:v,kw:[norm(v)],on:true,custom:true});$("setupNew").value="";drawSetup()}
$("setupAdd").onclick=addSetup;
$("setupNew").addEventListener("keydown",function(e){if(e.key==="Enter"){e.preventDefault();addSetup()}});
$("setupForm").addEventListener("submit",function(e){
  e.preventDefault();addSetup();
  cfg.types=setupSel.filter(function(t){return t.on}).map(function(t){return {id:uid(),name:t.name,kw:t.kw,custom:!!t.custom}});
  cfg.accountant=$("setupAcc").value.trim();cfg.onboarded=true;saveCfg();
  $("setupDlg").close();loadMonth();
  if(!accounts.length)openSettings();
});

/* ---------- ayarlar ---------- */
var draftTypes=[];
function drawTypeRows(){
  $("typeRows").innerHTML=draftTypes.map(function(t,i){return '<div class="trow"><div class="field"><input type="text" id="tn'+i+'" value="'+esc(t.name)+'" aria-label="Tür adı"><input type="text" id="tk'+i+'" value="'+esc(t.kw.join(", "))+'" aria-label="Anahtar kelimeler" placeholder="anahtar kelimeler"></div><button type="button" class="btn" data-del="'+i+'">Sil</button></div>'}).join("")||'<p class="muted small" style="margin:0">Henüz tür yok.</p>';
}
function readTypeRows(){draftTypes.forEach(function(t,i){var n=$("tn"+i),k=$("tk"+i);if(n)t.name=n.value.trim()||t.name;if(k)t.kw=k.value.split(",").map(function(s){return norm(s).trim()}).filter(Boolean)})}
function drawAccounts(){
  $("accList").innerHTML=accounts.map(function(a){return '<div class="row" style="align-items:center;justify-content:space-between"><span style="overflow-wrap:anywhere">'+esc(a.email)+'</span><button type="button" class="btn" data-rm="'+esc(a.id)+'">Kaldır</button></div>'}).join("")||'<p class="muted small" style="margin:0">Henüz hesap eklenmedi.</p>';
}
function openSettings(){
  draftTypes=JSON.parse(JSON.stringify(cfg.types));$("setAcc").value=cfg.accountant||"";
  $("setCid").value=N?N.getClientId():"";
  drawTypeRows();drawAccounts();
  if(!$("settingsDlg").open)$("settingsDlg").showModal();
}
$("openSettings").onclick=openSettings;
$("accList").onclick=function(e){var b=e.target.closest("[data-rm]");if(b&&N)N.removeAccount(b.dataset.rm)};
$("accAdd").onclick=function(){
  if(!N){notice("Hesap ekleme yalnızca Android uygulamasında çalışır.");return}
  var cid=$("setCid").value.trim();
  if(!cid){$("setCid").focus();notice("Önce Microsoft uygulama kimliğini (Client ID) gir.");$("settingsDlg").close();return}
  N.setClientId(cid);
  var r=N.addAccount();
  if(r!=="ok")notice("Giriş sayfası açılamadı. Client ID'yi kontrol et.");
};
$("typeRows").onclick=function(e){var b=e.target.closest("[data-del]");if(!b)return;readTypeRows();draftTypes.splice(+b.dataset.del,1);drawTypeRows()};
function addType(){var v=$("setNew").value.trim();if(!v)return;readTypeRows();var p=PRESETS.filter(function(x){return norm(x.name)===norm(v)})[0];draftTypes.push(p?{id:uid(),name:p.name,kw:p.kw.slice()}:{id:uid(),name:v,kw:[norm(v)],custom:true});$("setNew").value="";drawTypeRows()}
$("setAdd").onclick=addType;
$("setNew").addEventListener("keydown",function(e){if(e.key==="Enter"){e.preventDefault();addType()}});
$("setCancel").onclick=function(){$("settingsDlg").close()};
$("settingsForm").addEventListener("submit",function(e){
  e.preventDefault();addType();readTypeRows();
  cfg.types=draftTypes;cfg.accountant=$("setAcc").value.trim();cfg.onboarded=true;saveCfg();
  if(N)N.setClientId($("setCid").value.trim());
  $("settingsDlg").close();loadMonth();
});
window.onAccountsChanged=function(msg){
  loadAccounts();
  if($("settingsDlg").open)drawAccounts();
  notice(msg||"");
  if(!msg&&accounts.length&&$("settingsDlg").open&&cfg.onboarded){$("settingsDlg").close()}
  loadMonth();
};

/* ---------- muhasebeciye gönder ---------- */
var sendBusy=false,sendDone=false;
function sendRows(){var g=monthInvoices(),rows=[];cfg.types.forEach(function(t){(g.by[t.id]||[]).forEach(function(it){rows.push({type:t.name,it:it})})});return rows}
$("openSend").onclick=function(){
  var rows=sendRows();sendDone=false;
  $("sendTitle").textContent=monthLabel()+" faturalarını gönder";
  $("sendTo").value=cfg.accountant||"";
  $("sendList").innerHTML=rows.map(function(r){return '<li><span>'+esc(r.type)+" · "+esc(r.it.senderName||r.it.sender||"")+'</span><span>'+esc(amountOf(r.it)||dateOf(r.it))+'</span></li>'}).join("")||'<li><span class="muted">Bu ay için listelenen fatura yok.</span></li>';
  var left=rows.filter(function(r){return !cfg.fwd[r.it.id]}).length;
  $("sendNote").textContent=rows.length?"Daha önce iletilmemiş "+left+" fatura maili ekleriyle birlikte iletilir, ardından tek bir özet maili gider. Mailler Outlook hesabından çıkar ve Gönderilenler'de görünür.":"";
  $("sendResult").textContent="";
  $("sendGo").disabled=!rows.length||!accounts.length;$("sendGo").hidden=false;
  $("sendDlg").showModal();
};
$("sendCancel").onclick=function(){if(!sendBusy)$("sendDlg").close()};
$("sendForm").addEventListener("submit",async function(e){
  e.preventDefault();if(sendBusy||sendDone||!accounts.length)return;
  var to=$("sendTo").value.trim(),rows=sendRows();if(!to||!rows.length)return;
  sendBusy=true;$("sendGo").disabled=true;$("sendCancel").disabled=true;
  var res=$("sendResult"),label=monthLabel(),fail=[],rcpt=[{emailAddress:{address:to}}];
  cfg.accountant=to;saveCfg();
  for(var i=0;i<rows.length;i++){var r=rows[i];
    if(cfg.fwd[r.it.id])continue;
    res.textContent="İletiliyor ("+(i+1)+"/"+rows.length+"): "+r.type+"…";
    try{await graph(r.it.acc||accounts[0].id,"POST","/me/messages/"+encodeURIComponent(r.it.id)+"/forward",{comment:label+" "+r.type+" faturası",toRecipients:rcpt});cfg.fwd[r.it.id]=1;saveCfg()}
    catch(err){fail.push({r:r,err:err})}
  }
  res.textContent="Özet maili gönderiliyor…";
  var body="<p>Merhaba,</p><p>"+esc(label)+" dönemine ait faturaların listesi aşağıda. Fatura mailleri ayrıca iletildi.</p><table border=\"1\" cellpadding=\"6\" style=\"border-collapse:collapse\"><tr><th>Tür</th><th>Gönderen</th><th>Tarih</th><th>Tutar</th><th>Konu</th></tr>"
    +rows.map(function(r){return "<tr><td>"+esc(r.type)+"</td><td>"+esc(r.it.senderName||r.it.sender||"")+"</td><td>"+esc(dateOf(r.it))+"</td><td>"+esc(amountOf(r.it))+"</td><td>"+esc(r.it.subject||"")+"</td></tr>"}).join("")+"</table>";
  var ok=false,sendErr=null;
  try{await graph(accounts[0].id,"POST","/me/sendMail",{message:{subject:label+" faturaları",body:{contentType:"HTML",content:body},toRecipients:rcpt},saveToSentItems:true});ok=true}catch(err){sendErr=err}
  sendBusy=false;$("sendCancel").disabled=false;
  if(ok&&!fail.length){sendDone=true;cfg.sent[ymKey()]={at:Date.now(),to:to};saveCfg();$("sendGo").hidden=true}
  else{$("sendGo").disabled=false}
  var h=ok?"<p><strong>Özet maili gönderildi.</strong></p>":"<p><strong>Özet maili gönderilemedi.</strong> "+esc(errText(sendErr))+"</p>";
  if(fail.length){h+="<p>Şu faturalar iletilemedi ("+esc(errText(fail[0].err))+"). Gönder'e tekrar basarsan yalnızca bunlar yeniden denenir, özet maili ise bir kez daha gider:</p><ul>"+fail.map(function(f){return "<li>"+esc(f.r.type)+" · "+esc(f.r.it.senderName||f.r.it.sender||"")+"</li>"}).join("")+"</ul>"}
  else if(ok){h+="<p>Tüm fatura mailleri iletildi.</p>"}
  res.innerHTML=h;render();
});

/* ---------- açılış ---------- */
var saved=lsGet("fk_cfg");
if(saved){for(var k in cfg){if(saved[k]!==undefined)cfg[k]=saved[k]}}
loadAccounts();
if(!N)notice("Bu sayfa Android uygulamasının içinde çalışır.");
if(!cfg.onboarded){render();openSetup()}else{loadMonth()}
})();
