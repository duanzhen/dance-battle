import { expect, it } from 'vitest';
import { ringSeat } from './ring';

it('单人居中，双人分列左右', () => {
  expect(ringSeat(0, 1).left).toBe('50%');
  expect(parseFloat(ringSeat(0, 2).left)).toBeLessThan(50);
  expect(parseFloat(ringSeat(1, 2).left)).toBeGreaterThan(50);
});

it('多人头像等半径排布、互不重叠且不越界', () => {
  for (let n = 2; n <= 32; n++) {
    const points = Array.from({ length: n }, (_, i) => ringSeat(i, n)).map(p =>
      [parseFloat(p.left) - 50, parseFloat(p.top) - 50, parseFloat(p.width)]
    );
    points.forEach(([x, y, size], i) => {
      const [a, b] = points[(i + 1) % n];
      expect(Math.hypot(x, y)).toBeCloseTo(Math.hypot(a, b));
      expect(Math.hypot(x - a, y - b)).toBeGreaterThan(size);
      expect(Math.hypot(x, y) + size / 2).toBeLessThanOrEqual(50);
    });
  }
});
