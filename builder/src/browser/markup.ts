/**
 * Keeps only the elements and attributes a picture of an app needs, and says what it left out. A list of what is allowed
 * can't miss a trick the way a list of what is forbidden can.
 *
 * It runs inside a page, so it can't use anything from outside this function. It works in an empty document of its own:
 * there, no image or form can stand in for one of the page's functions by having its name.
 */
export function cleanMarkup(html: string): { content: DocumentFragment; refused: string[]; links: string[] } {
  const elements =
    'a,abbr,article,aside,b,blockquote,br,button,caption,code,col,colgroup,datalist,dd,del,details,dialog,div,dl,dt,em,fieldset,figcaption,figure,footer,h1,h2,h3,h4,h5,h6,header,hr,i,img,input,ins,kbd,label,legend,li,main,mark,menu,meter,nav,ol,optgroup,option,output,p,picture,pre,progress,q,s,search,section,select,small,span,strong,sub,summary,sup,table,tbody,td,textarea,tfoot,th,thead,time,tr,u,ul,var,wbr,' +
    'svg,circle,clipPath,defs,desc,ellipse,g,line,linearGradient,mask,path,pattern,polygon,polyline,radialGradient,rect,stop,symbol,text,title,tspan,use';
  const attributes = new Set(
    (
      'id class title lang dir hidden role tabindex inert open for type value placeholder checked selected disabled readonly required multiple min max step minlength maxlength pattern size rows cols wrap label list low high optimum inputmode enterkeyhint autocomplete autocapitalize spellcheck datetime cite colspan rowspan scope span start reversed alt width height ' +
      'xmlns viewBox preserveAspectRatio x y x1 y1 x2 y2 cx cy r rx ry fx fy dx dy d points offset pathLength transform transform-origin gradientUnits gradientTransform spreadMethod patternUnits patternTransform patternContentUnits clipPathUnits maskUnits clip-path clip-rule mask fill fill-opacity fill-rule stroke stroke-width stroke-linecap stroke-linejoin stroke-dasharray stroke-dashoffset stroke-miterlimit stroke-opacity stop-color stop-opacity opacity color vector-effect paint-order shape-rendering focusable ' +
      'text-anchor dominant-baseline alignment-baseline font-family font-size font-weight font-style letter-spacing textLength lengthAdjust'
    ).split(' '),
  );
  const template = new DOMParser().parseFromString('', 'text/html').createElement('template');
  template.innerHTML = html;
  const refused = new Set<string>();
  // Forms go here too. They are the only elements whose own properties a field inside them can replace.
  for (const element of template.content.querySelectorAll(`:not(${elements})`)) {
    refused.add(`<${Reflect.get(Element.prototype, 'localName', element)}>`);
    Element.prototype.remove.call(element);
  }
  const links = new Set<string>();
  for (const element of template.content.querySelectorAll('*')) {
    for (const { name, value } of [...element.attributes]) {
      if (attributes.has(name) || /^(aria|data)-/.test(name)) continue;
      // Radio buttons need a name. On an image it could replace a function of the page.
      if (name === 'name' && ['input', 'details'].includes(element.localName)) continue;
      if (name === 'href' && element.localName === 'use') continue; // Looked at below.
      if (name === 'src' && element.localName === 'img' && value.startsWith('data:image/')) continue;
      refused.add(`The attribute ${name}`);
      element.removeAttribute(name);
    }
    const to = element.getAttribute('data-go');
    if (to !== null) links.add(to);
  }
  // A drawing that is repeated is copied to where it is wanted, so nothing in the page points anywhere. Only a symbol that
  // repeats nothing itself, because those could multiply without end.
  for (const use of [...template.content.querySelectorAll('use')]) {
    const name = use.getAttribute('href')?.slice(1);
    const found = [...template.content.querySelectorAll('[id]')].filter((e) => e.getAttribute('id') === name);
    const symbol = found[0];
    if (
      use.getAttribute('href')?.[0] !== '#' ||
      found.length !== 1 ||
      symbol!.localName !== 'symbol' ||
      symbol!.querySelector('use') ||
      use.closest('symbol')
    ) {
      refused.add(
        '<use> for anything but one <symbol> with its own id on the same screen, or inside another <symbol>,',
      );
      use.remove();
      continue;
    }
    const copy = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    for (const { name, value } of [...symbol!.attributes, ...use.attributes])
      if (name !== 'id' && name !== 'href') copy.setAttribute(name, value);
    const id = use.getAttribute('id');
    if (id) copy.setAttribute('id', id);
    copy.append(...[...symbol!.childNodes].map((n) => n.cloneNode(true)));
    for (const e of copy.querySelectorAll('[id]')) e.removeAttribute('id');
    use.replaceWith(copy);
  }
  return { content: template.content, refused: [...refused], links: [...links] };
}
