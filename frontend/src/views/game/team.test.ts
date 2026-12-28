import { describe, expect, it } from 'vitest';
import { teamName } from './team';

describe('队伍展示', () => {
  it('保留单人和待定席位原名', () => {
    expect(teamName(undefined, '待定')).toBe('待定');
    expect(teamName([{ name: '甲' }], 'A')).toBe('A');
  });
  it('按成员顺序展示，不合并同名选手', () => {
    expect(teamName([{ name: '甲' }, { name: '甲' }, { name: '乙' }], 'A')).toBe('甲 · 甲 · 乙');
  });
});
