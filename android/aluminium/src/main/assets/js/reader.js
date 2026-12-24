(function(){
 var KEEP={P:1,H1:1,H2:1,H3:1,H4:1,H5:1,H6:1,UL:1,OL:1,LI:1,IMG:1,FIGURE:1,FIGCAPTION:1,BLOCKQUOTE:1,PRE:1,CODE:1,A:1,TABLE:1,THEAD:1,TBODY:1,TR:1,TD:1,TH:1,EM:1,STRONG:1,B:1,I:1,BR:1,HR:1,SUP:1,SUB:1,DL:1,DT:1,DD:1};
 var NO=/(^|[\s_-])(comment|sidebar|footer|foot|nav|navigation|menu|tabs|page-actions|share|social|promo|related|advert|ad|ads|banner|cookie|popup|newsletter|subscribe|breadcrumb|toolbar|hidden|modal|recirc)([\s_-]|$)/i;
 function skip(e){var t=e.tagName;if(/^(SCRIPT|STYLE|NOSCRIPT|IFRAME|FORM|BUTTON|INPUT|SELECT|TEXTAREA|NAV|ASIDE|FOOTER|SVG|CANVAS|VIDEO|AUDIO|TEMPLATE|DIALOG)$/i.test(t))return true;if(e.hidden||e.getAttribute('aria-hidden')==='true'||/^(navigation|tablist|toolbar|menu|menubar|banner|search|contentinfo)$/.test(e.getAttribute('role')||''))return true;var n=(typeof e.className==='string'?e.className:'')+' '+(e.id||'');return NO.test(n)&&!/^(ARTICLE|MAIN|BODY|P)$/i.test(t)}
 var score=new Map();
 document.querySelectorAll('p,pre,blockquote,li,td').forEach(function(p){var t=(p.innerText||'').trim();if(t.length<30)return;for(var a=p;a;a=a.parentElement)if(a!==document.body&&skip(a))return;var links=0;p.querySelectorAll('a').forEach(function(a){links+=(a.innerText||'').length});if(links>t.length*.5)return;var s=1+t.split(/[,;，、]/).length+Math.min(3,t.length/100);if(p.tagName==='LI'||p.tagName==='TD')s*=.4;var a=p.parentElement,d=1;for(var i=0;a&&i<4;i++){score.set(a,(score.get(a)||0)+s*d);d*=i?.6:.75;a=a.parentElement}});
 var best=null,top=0;score.forEach(function(s,e){if(s>top){top=s;best=e}});
 var art=document.querySelectorAll('article,[role=article],main');for(var i=0;i<art.length;i++)if(best&&art[i].contains(best)&&(art[i].innerText||'').length<(best.innerText||'').length*3){best=art[i];break}
 var words=best?(best.innerText||'').trim().split(/\s+/).length:0;
 if(!best||words<60)return JSON.stringify({error:'There is no article on this page'});
 function esc(s){return s.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;')}
 function out(n){if(n.nodeType===3)return esc(n.textContent);if(n.nodeType!==1||skip(n))return '';var t=n.tagName.toUpperCase(),s='';
  if(t==='IMG'){var u=n.currentSrc||n.src||n.getAttribute('data-src')||'';try{u=new URL(u,location.href).href}catch(e){return ''}if(!/^https?:/.test(u)||n.naturalWidth&&n.naturalWidth<80)return '';return '<img src="'+esc(u)+'" alt="'+esc(n.alt||'')+'">'}
  for(var c=n.firstChild;c;c=c.nextSibling)s+=out(c);if(t==='BR'||t==='HR')return '<'+t+'>';
  if(t==='A'){return /^https?:/.test(n.href)?'<a href="'+esc(n.href)+'">'+s+'</a>':s}
  if(KEEP[t])return s.trim()||t==='TD'?'<'+t+'>'+s+'</'+t+'>':'';
  if(/^(DIV|SECTION|ARTICLE)$/.test(t)&&s.trim()&&!/<(p|h\d|ul|ol|figure|img|blockquote|pre|table|dl)/i.test(s))return '<p>'+s+'</p>';return s}
 var m=function(q){var e=document.querySelector(q);return e?(e.content||e.innerText||'').trim():''};
 return JSON.stringify({title:m('meta[property="og:title"]')||m('h1')||document.title,by:m('meta[name=author]')||m('[rel=author]')||'',site:m('meta[property="og:site_name"]')||location.hostname.replace(/^www\./,''),html:out(best),text:(best.innerText||'').trim().slice(0,200000),words:words,rtl:getComputedStyle(best).direction==='rtl'})
})()
