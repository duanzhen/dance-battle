// 相邻头像圆心距为 2r·sin(π/n)，同时给姓名牌留出间隔。
export function ringSeat(index: number, count: number) {
  if (count <= 1) return { left: '50%', top: '50%', width: '100%' };
  const chord = Math.sin(Math.PI / count);
  const diameter = (92 * chord) / (1.12 + chord);
  const radius = (96 - diameter) / 2;
  const angle = (2 * Math.PI * index) / count - (count === 2 ? Math.PI : Math.PI / 2);
  return {
    left: 50 + radius * Math.cos(angle) + '%',
    top: 50 + radius * Math.sin(angle) + '%',
    width: diameter + '%'
  };
}
