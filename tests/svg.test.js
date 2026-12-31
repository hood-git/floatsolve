const assert = require('node:assert/strict');
const {tokenize} = require('../assets/math/answer.js');
const parts = (s, stream = false) => tokenize(s, stream).filter(x => x.value);
const svg = '<svg viewBox="0 0 200 100"><text>测试</text></svg>';
const fence = '```';
for (const lang of ['svg', 'xml', 'HTML', '']) {
    const src = fence + lang + '\n<?xml version="1.0"?>\n' + svg + '\n' + fence;
    assert.deepEqual(parts(src), [{type:'svg', value:svg}]);
}
assert.deepEqual(parts(svg + '面积 $x$' + svg).map(p => p.type), ['svg', 'text', 'inline', 'svg']);
assert.equal(parts('<svg><!-- </svg> -->' + svg + '</svg>')[0].type, 'svg');
assert.equal(parts(fence + 'svg\n<sv', true)[0].type, 'pending');
assert.equal(parts('<svg><text>abc', true)[0].type, 'pending');
assert.equal(parts('<svg><text>abc')[0].type, 'text');
assert.equal(parts('`' + svg + '`')[0].type, 'code');
assert.equal(parts(fence + 'js\n' + svg + '\n' + fence)[0].type, 'pre');
assert.equal(parts(fence + 'svg\n' + svg + 'other\n' + fence)[0].type, 'pre');
console.log('SVG tokenizer tests passed');
