package ps.mgtik.hotspot.domain.advertising

/**
 * AdRuntime - سكربت المتصفح الذي يطبّق الإجراءات وقواعد العرض داخل صفحة Login. يُقرأ كله من `data-cfg` (أرقام وقوائم ثابتة فقط، لا نصوص مستخدم).
 *
 * قيود ثابتة (تفحصها الاختبارات):
 *  - IIFE بلا متغيرات عامة، ومغلّف بـ try/catch فلا يكسر سكربت Login الأصلي؛
 *  - لا علامة دولار إطلاقاً (RouterOS يستبدل صيغة $(...) في ملفات Hotspot)؛
 *  - ES5 فقط (متصفحات هواتف الزبائن القديمة)؛ لا مكتبات، لا شبكة، لا document.write؛
 *  - التنسيق بين الإعلانات المتعددة عبر أحداث على document فقط (mgtik-ad-closed) وسمة data-mgtik-open على جذر الإعلان؛
 *  - العدّادات في localStorage بمفتاح يتضمن رمز إعادة التعيين؛ إن تعذّر التخزين تُستعمل ذاكرة الصفحة (يظهر الإعلان ولا يُكسر شيء).
 *
 * مفاتيح cfg: k النوع، p الموضع، d تأخير الظهور (ث)، ac إغلاق تلقائي (ث)، cd عدّاد، ph إيقاف عند التمرير،
 * cb زر الإغلاق (SHOW/DELAYED/HIDDEN)، cr ثواني كشف الزر، bd/es إغلاق بالنقر خارجاً/Escape، am مدة الحركة (ms)،
 * cl النقر على الجسم، lp دورات الشريط، an شريط متحرك، fr/iv/mx التكرار والفاصل والسقف، tok رمز التعيين،
 * ra إعادة الظهور {t,s,m}، sc الجدول {s,e,dm,f,t} أو null، au الجمهور، pr الأولوية، pv معاينة (يتجاوز الشروط ولا يحفظ).
 */
object AdRuntime {
    private const val PLACEHOLDER = "__ID__"

    private val TEMPLATE = """
(function(){try{
var r=document.getElementById('mgtik-ad-__ID__');
if(!r||r.getAttribute('data-bound'))return;
r.setAttribute('data-bound','1');
var c=JSON.parse(r.getAttribute('data-cfg')),m=r.querySelector('.mgtik-main');
if(!m)return;
var modal=c.k==='POPUP',pv=!!c.pv;
var KEY='mgtik_ad_'+'__ID__'+'_'+c.tok,SKEY='mgtik_ad_s_'+'__ID__'+'_'+c.tok;
var mem={};
function sg(s,k){try{return window[s].getItem(k);}catch(e){return mem[s+k]||null;}}
function ss(s,k,v){try{window[s].setItem(k,v);}catch(e){mem[s+k]=v;}}
function now(){return new Date().getTime();}
function rd(){var o=null;try{o=JSON.parse(sg('localStorage',KEY)||'null');}catch(e){}
if(!o||typeof o!=='object')o={};return{n:+o.n||0,t:+o.t||0,h:+o.h||0};}
function wr(o){if(!pv)ss('localStorage',KEY,JSON.stringify(o));}
function mob(){return /Mobi|Android|iPhone|iPad|iPod/i.test(navigator.userAgent||'');}
function base(){
if(pv)return true;
if(c.au==='MOBILE'&&!mob())return false;
if(c.au==='DESKTOP'&&mob())return false;
var t=now(),s=c.sc;
if(s){
var d=new Date(t),mn=d.getHours()*60+d.getMinutes();
if(s.s&&t<s.s)return false;
if(s.e&&t>=s.e)return false;
if(!((s.dm>>d.getDay())&1))return false;
if(s.f<s.t){if(mn<s.f||mn>=s.t)return false;}
else if(s.f>s.t){if(mn<s.f&&mn>=s.t)return false;}
}
var o=rd();
if(o.h===-1||o.h>t)return false;
return true;}
function fresh(){
if(!base())return false;
if(pv)return true;
var o=rd(),t=now();
if(c.mx>0&&o.n>=c.mx)return false;
if(c.fr==='PER_SESSION'&&sg('sessionStorage',SKEY))return false;
if(c.fr==='INTERVAL'&&o.t&&t-o.t<c.iv*60000)return false;
return true;}
var open=false,seen=false,rep=0,el=0,remain=0,locked=false,hov=false,lastAct=now();
var tTick=0,tRe=0,tIdle=0;
var xb=m.querySelector('.mgtik-x'),cnt=m.querySelector('.mgtik-count'),bar=m.querySelector('.mgtik-bar');
var rv=m.querySelectorAll('[data-after]');
function fire(){var e;try{e=new Event('mgtik-ad-closed');}catch(x){e=document.createEvent('Event');e.initEvent('mgtik-ad-closed',true,true);}document.dispatchEvent(e);}
function waitOther(){var f=function(){document.removeEventListener('mgtik-ad-closed',f);setTimeout(show,60+c.pr*20);};document.addEventListener('mgtik-ad-closed',f);}
function upd(){
if(cnt)cnt.textContent=remain>0?remain:0;
if(bar)bar.style.width=(c.ac>0?Math.max(0,remain)/c.ac*100:0)+'%';}
function tick(){
el++;
if(locked){var left=c.cr-el;if(left<=0){locked=false;if(xb){xb.disabled=false;xb.innerHTML='&times;';}}else if(xb){xb.textContent=left;}}
for(var i=0;i<rv.length;i++){if(el>=(+rv[i].getAttribute('data-after')||0))rv[i].style.display='';}
if(c.ac>0){if(!(c.ph&&hov)){remain--;upd();}if(remain<=0)dismiss('auto');}}
function show(){
if(open)return;
if(modal&&document.querySelector('[data-mgtik-open]')){waitOther();return;}
open=true;
if(modal)r.setAttribute('data-mgtik-open','1');
m.style.display=modal?'flex':'block';
if(!seen){seen=true;var o=rd();o.n++;o.t=now();wr(o);if(!pv)ss('sessionStorage',SKEY,'1');}
m.classList.add('mgtik-pre');
setTimeout(function(){m.classList.remove('mgtik-pre');},30);
el=0;remain=c.ac;locked=(c.cb==='DELAYED'&&!!xb);
if(locked){xb.disabled=true;xb.textContent=c.cr;}
for(var i=0;i<rv.length;i++){if((+rv[i].getAttribute('data-after')||0)>0)rv[i].style.display='none';}
upd();
clearInterval(tTick);tTick=setInterval(tick,1000);}
function dismiss(why){
if(!open)return;
if(why==='x'&&locked)return;
open=false;clearInterval(tTick);
m.classList.add('mgtik-out');
setTimeout(function(){if(!open){m.style.display='none';}m.classList.remove('mgtik-out');},c.am);
if(modal)r.removeAttribute('data-mgtik-open');
fire();
if(why!=='hide')plan();}
function plan(){
var a=c.ra;
if(!a||a.t==='NONE'||rep>=a.m)return;
clearTimeout(tRe);clearInterval(tIdle);
if(a.t==='TIMER'){tRe=setTimeout(again,a.s*1000);}
else{lastAct=now();tIdle=setInterval(function(){if(now()-lastAct>=a.s*1000){clearInterval(tIdle);again();}},1000);}}
function again(){
if(open||!base())return;
if(modal){var ae=document.activeElement;if(ae&&['INPUT','TEXTAREA','SELECT'].indexOf(ae.tagName)>=0){clearTimeout(tRe);tRe=setTimeout(again,5000);return;}}
rep++;show();}
m.addEventListener('mouseenter',function(){hov=true;});
m.addEventListener('mouseleave',function(){hov=false;});
m.addEventListener('click',function(e){
var t=e.target;
if(modal&&t===m){if(c.bd)dismiss('x');return;}
while(t&&t!==m&&!(t.getAttribute&&t.getAttribute('data-a')))t=t.parentNode;
if(!t||t===m){
if(c.cl){var f=m.querySelector('a[data-a="NAV"]');if(f)f.click();}
return;}
var a=t.getAttribute('data-a');
if(a==='X'){dismiss('x');}
else if(a==='CLOSE'){dismiss('close');}
else if(a==='HIDE'){var mi=+t.getAttribute('data-min')||0,o=rd();o.h=mi>0?now()+mi*60000:-1;wr(o);dismiss('hide');}
else if(a==='MORE'){if(m.classList.contains('mgtik-more'))m.classList.remove('mgtik-more');else m.classList.add('mgtik-more');}
else if(a==='PAUSE'){if(m.classList.contains('mgtik-paused'))m.classList.remove('mgtik-paused');else m.classList.add('mgtik-paused');}
else if(a==='NAV'){if(t.getAttribute('data-then')==='1')setTimeout(function(){dismiss('close');},0);}
});
if(modal)document.addEventListener('keydown',function(e){if(open&&c.es&&(e.key==='Escape'||e.keyCode===27))dismiss('x');});
if(c.ra&&c.ra.t==='IDLE'){var ev=['mousemove','keydown','touchstart','scroll','click'];for(var j=0;j<ev.length;j++)document.addEventListener(ev[j],function(){lastAct=now();},true);}
var tr=m.querySelector('.mgtik-track');
if(tr&&c.lp>0){var it=0,h=function(){it++;if(it>=c.lp)dismiss('auto');};tr.addEventListener('animationiteration',h);tr.addEventListener('webkitAnimationIteration',h);}
var ms=m.querySelectorAll('.mgtik-msg');
if(ms.length>1&&!c.an){var ix=0;setInterval(function(){if(!open)return;ms[ix].classList.remove('mgtik-on');ix=(ix+1)%ms.length;ms[ix].classList.add('mgtik-on');},4000);}
if(fresh())setTimeout(show,c.d*1000+c.pr*20);
}catch(e){}})();
""".trimIndent()

    fun script(id: String): String {
        require(AdBlockCodec.isValidId(id)) { "invalid ad id" }
        return TEMPLATE.replace(PLACEHOLDER, id)
    }
}
