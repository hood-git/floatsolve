'use strict';

// Run after table recognition. A cell's code always stays inline.
const CodeCards = (() => {
    const names = {
        c:'C', cpp:'C++', arduino:'Arduino', csharp:'C#', java:'Java', kotlin:'Kotlin',
        python:'Python', javascript:'JavaScript', typescript:'TypeScript', jsx:'JSX', tsx:'TSX',
        markup:'HTML', xml:'XML', css:'CSS', json:'JSON', yaml:'YAML', sql:'SQL', bash:'Bash',
        powershell:'PowerShell', php:'PHP', ruby:'Ruby', rust:'Rust', go:'Go', dart:'Dart',
        swift:'Swift', matlab:'MATLAB', r:'R', lua:'Lua', scala:'Scala', text:'文本'
    };
    const aliases = { 'c++':'cpp', 'c#':'csharp', ino:'arduino', py:'python', js:'javascript',
        ts:'typescript', html:'markup', yml:'yaml', sh:'bash', shell:'bash', ps1:'powershell',
        rs:'rust', rb:'ruby', kt:'kotlin', cs:'csharp', plaintext:'text', txt:'text' };
    function language(hint, source) {
        const key = (hint || '').trim().split(/\s+/)[0].toLowerCase().replace(/^language-/, '');
        if (key) return Object.prototype.hasOwnProperty.call(aliases, key) ? aliases[key] : key;
        if (/\b(pinMode|digitalWrite|digitalRead|analogRead|analogWrite|delay)\s*\(|\bSerial\./.test(source)) return 'arduino';
        if (/\bstd::|#include\s*<iostream>/.test(source)) return 'cpp';
        if (/#include\s*[<"]|\b(?:printf|scanf|puts)\s*\(|\b(?:int|float|char|double|void)\s+\w+/.test(source)) return 'c';
        if (/^\s*(?:def\s+\w+\(|from\s+\S+\s+import\s|print\()/m.test(source)) return 'python';
        if (/^\s*(?:const |let |var |console\.|function )/m.test(source)) return 'javascript';
        if (/^\s*(?:select\s+.+\s+from|insert into|create table|update\s+\w+\s+set)\b/i.test(source)) return 'sql';
        return '';
    }

    function statement(text) {
        return /^(?:[\w$.:>~-]+\s*\(.*\)|(?:(?:const|let|var|int|char|double|float|long|bool|auto)\s+)?[\w$.]+\s*=[^=].*|return\s+.+);\s*$/.test(text.trim());
    }

    function prepare(parts) {
        const output = [];
        parts.forEach((part, i) => {
            if (part.type === 'code') {
                const prev = parts[i - 1], next = parts[i + 1];
                const alone = (!prev || (prev.type === 'text' && /(?:^|\n)[ \t]*$/.test(prev.value))) &&
                    (!next || (next.type === 'text' && /^[ \t]*(?:\n|$)/.test(next.value)));
                if (statement(part.value) || (alone && language('', part.value) && /\)$/.test(part.value.trim()))) {
                    output.push({type:'pre', value:part.value});
                    return;
                }
            }
            if (part.type !== 'text' || !part.value.includes(';')) {
                output.push(part);
                return;
            }
            // A standalone statement may also arrive without any Markdown delimiters.
            const lines = part.value.split('\n');
            let start = 0;
            for (let j = 0; j < lines.length; j++) {
                if (!statement(lines[j]) || (!j && i) ||
                        (j === lines.length - 1 && i + 1 < parts.length)) continue;
                if (j > start) output.push({type:'text', value:lines.slice(start, j).join('\n')});
                const first = j;
                while (j + 1 < lines.length && statement(lines[j + 1])) j++;
                output.push({type:'pre', value:lines.slice(first, j + 1).join('\n')});
                start = j + 1;
            }
            if (start < lines.length) output.push({type:'text', value:lines.slice(start).join('\n')});
        });
        return output;
    }

    // Construct nodes from tokens, never insert generated markup as HTML.
    function append(parent, token) {
        if (typeof token === 'string') {
            parent.appendChild(document.createTextNode(token));
        } else if (Array.isArray(token)) {
            token.forEach(t => append(parent, t));
        } else {
            const span = document.createElement('span');
            span.className = 'token ' + token.type;
            append(span, token.content);
            parent.appendChild(span);
        }
    }

    function highlight(pre, source, lang) {
        if (source.length <= 32000 && typeof Prism !== 'undefined' && lang !== 'text' &&
                Object.prototype.hasOwnProperty.call(names, lang) && Prism.languages[lang]) {
            try {
                append(pre, Prism.tokenize(source, Prism.languages[lang]));
                return;
            } catch (_) { /* A grammar failure must leave the code readable. */ }
        }
        pre.textContent = source;
    }

    // Keep the scroll container attached while more tokens arrive.
    function update(box, part) {
        const lang = language(part.language, part.value);
        const title = box.querySelector('.code-head span');
        title.textContent = Object.prototype.hasOwnProperty.call(names, lang) ? names[lang] :
            (/^[a-z0-9+#.-]{1,20}$/.test(lang) ? lang : '代码');
        const pre = box.querySelector('pre');
        const tokens = document.createDocumentFragment();
        highlight(tokens, part.value, lang);
        pre.textContent = '';
        pre.appendChild(tokens);
    }

    function build(part) {
        const box = document.createElement('section');
        box.className = 'code-card';
        const head = document.createElement('div');
        head.className = 'code-head';
        const title = document.createElement('span');
        const pre = document.createElement('pre');
        const button = document.createElement('button');
        button.type = 'button';
        button.textContent = '复制代码';
        let reset;
        button.onclick = event => {
            if (!event.isTrusted) return;
            const ok = window.CodeClipboard && window.CodeClipboard.copy(pre.textContent);
            button.textContent = ok ? '已复制' : '复制失败';
            clearTimeout(reset);
            reset = setTimeout(() => { button.textContent = '复制代码'; }, 1800);
        };
        head.appendChild(title);
        head.appendChild(button);
        box.appendChild(head);
        box.appendChild(pre);
        update(box, part);
        return box;
    }
    return {prepare, language, build, update};
})();
if (typeof module !== 'undefined') module.exports = CodeCards;
