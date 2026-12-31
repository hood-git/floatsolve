'use strict';

// Protect math and code before applying Markdown. The message itself is never HTML.
function tokenize(source, streaming) {
    const parts = [];
    const start = /```[^\n]*\n|`|\\[\[(]|\$\$?|\\begin\{(align\*?|equation\*?|gather\*?|multline\*?|aligned|cases|[bpvBV]?matrix)\}/g;
    let last = 0;
    let match;
    function escaped(pos) {
        let count = 0;
        while (pos > 0 && source[--pos] === '\\') count++;
        return count % 2 === 1;
    }
    while ((match = start.exec(source))) {
        if (escaped(match.index)) continue;
        const open = match[0];
        const blockCode = open.startsWith('```');
        const code = blockCode || open === '`';
        const environment = match[1];
        const end = environment ? '\\end{' + environment + '}' :
            blockCode ? '```' : open === '\\[' ? '\\]' : open === '\\(' ? '\\)' : open;
        const display = !!environment || open === '\\[' || open === '$$';
        if (open === '$' && /\s/.test(source[start.lastIndex])) continue;
        let close = source.indexOf(end, start.lastIndex);
        while (close !== -1 && escaped(close)) close = source.indexOf(end, close + end.length);
        if (close === -1 && !blockCode) {
            if (streaming && !code && open !== '$') {
                parts.push({type:'text', value:source.slice(last, match.index)});
                parts.push({type:'pending', value:'…'});
                return parts;
            }
            continue;
        }
        const until = close < 0 ? source.length : close;
        const after = close < 0 ? source.length : close + end.length;
        const value = environment ? source.slice(match.index, after) : source.slice(start.lastIndex, until);
        if (open === '$' && (!value || /[\r\n]|\s$/.test(value) || source[after] === '$')) continue;
        parts.push({type:'text', value:source.slice(last, match.index)});
        parts.push({type:code ? (blockCode ? 'pre' : 'code') : (display ? 'block' : 'inline'), value});
        last = start.lastIndex = after;
    }
    parts.push({type:'text', value:source.slice(last)});
    return parts;
}

// Reuse completed formulas across streamed updates so each TeX expression is parsed once.
let rendered = [];
function renderAnswer(source, streaming) {
    const next = [];
    const root = document.getElementById('answer');
    const fragment = document.createDocumentFragment();
    let bold = false;
    function addText(text) {
        const lines = text.split('\n');
        lines.forEach((line, i) => {
            if (i) {
                fragment.appendChild(document.createTextNode('\n'));
                bold = false;
            }
            const heading = /^(#{1,6})\s+/.exec(line);
            if (heading) line = line.slice(heading[0].length);
            line = line.replace(/^\s*[-*]\s+/, '• ');
            for (const chunk of line.split(/(\*\*|__)/)) {
                if (chunk === '**' || chunk === '__') {
                    bold = !bold;
                } else if (chunk) {
                    const span = document.createElement(bold || heading ? 'strong' : 'span');
                    if (heading) span.className = 'heading';
                    span.textContent = chunk;
                    fragment.appendChild(span);
                }
            }
        });
    }
    const parts = tokenize(source.replace(/\r\n?/g, '\n'), streaming);
    for (let i = 0; i < parts.length; ++i) {
        const part = parts[i];
        if (part.type === 'text') {
            let text = part.value;
            if (i && parts[i - 1].type === 'block') text = text.replace(/^\s*\n/, '');
            if (i + 1 < parts.length && parts[i + 1].type === 'block') text = text.replace(/\n\s*$/, '');
            addText(text);
            continue;
        }
        if (part.type === 'code' || part.type === 'pre' || part.type === 'pending') {
            const node = document.createElement(part.type === 'pending' ? 'span' : part.type);
            node.textContent = part.value;
            fragment.appendChild(node);
            continue;
        }
        const display = part.type === 'block';
        const previous = rendered[next.length];
        if (previous && previous.type === part.type && previous.value === part.value) {
            next.push(previous);
            fragment.appendChild(previous.node);
            continue;
        }
        const holder = document.createElement(display ? 'div' : 'span');
        holder.className = display ? 'formula' : 'inline';
        try {
            if (part.value.length > 8192) throw new Error('oversize');
            const tex = part.value.trim();
            // Make stacked fractions legible at phone text sizes, even in a sentence.
            const style = !display && /\\frac\b/.test(tex) ? '\\displaystyle ' : '';
            katex.render(style + tex, holder, {
                displayMode: display, throwOnError: true, strict: 'ignore', trust: false,
                maxSize: 20, maxExpand: 500, output: 'htmlAndMathml'
            });
        } catch (_) {
            holder.className = 'fallback';
            holder.textContent = part.value;
        }
        next.push({type: part.type, value: part.value, node: holder});
        fragment.appendChild(holder);
    }
    rendered = next;
    root.textContent = '';
    root.appendChild(fragment);
    fitMath();
    document.fonts.ready.then(fitMath);
    return true;
}

function fitMath() {
    const width = document.getElementById('answer').clientWidth;
    if (!width) return;
    for (const box of document.querySelectorAll('.formula,.inline')) {
        const math = box.querySelector('.katex');
        if (!math) continue;
        box.style.fontSize = '';
        box.classList.remove('wide');
        const actual = math.getBoundingClientRect().width;
        if (actual > width) {
            box.style.fontSize = Math.max(.8, (width - 4) / actual) + 'em';
            if (actual * .8 > width - 4) box.classList.add('wide');
        }
    }
}

if (typeof window !== 'undefined') window.addEventListener('resize', fitMath);
if (typeof module !== 'undefined') module.exports = {tokenize};
