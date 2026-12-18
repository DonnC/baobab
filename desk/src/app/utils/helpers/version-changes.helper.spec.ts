import { buildCodeDiff } from './version-changes.helper';
import { DIAGNOSTIC_TEXT_LIMIT } from './diagnostic-text.helper';
describe('Bounded version code previews', () => {
  it('keeps ordinary diffs useful', () => {
    const lines = buildCodeDiff('before', 'after');
    expect(lines.some(line => line.type === 'removed' && line.content === 'before')).toBe(true);
    expect(lines.some(line => line.type === 'added' && line.content === 'after')).toBe(true);
  });
  it('avoids a quadratic matrix for large line counts', () => {
    expect(buildCodeDiff('a\n'.repeat(1000), 'b\n'.repeat(1000))).toEqual([{ type: 'unchanged', lineNumber: null, content: 'Code diff preview omitted because the change is too large.' }]);
  });
  it('bounds characters before splitting code', () => {
    expect(buildCodeDiff('x'.repeat(DIAGNOSTIC_TEXT_LIMIT + 1), 'next')[0].lineNumber).toBeNull();
  });
});
