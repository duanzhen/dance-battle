export interface TeamMember {
  playerId: string;
  name: string;
  avatar?: string;
  captured?: boolean;
}

export function teamName(members: { name: string; playerId?: string; id?: string | number }[] | undefined | null, fallback: string) {
  return members && members.length > 1 ? members.map((p) => p.name || '#' + (p.playerId || p.id)).join(' · ') : fallback;
}
