/**
 * The Help guides. To add one: put a Markdown file in public/guides/ and add its entry here.
 * The files are served to anyone who asks for them, so they must hold nothing secret; `audience`
 * only decides what is relevant to show.
 */
export type Audience = 'everyone' | 'brand' | 'platform';

export interface Guide {
  /** file name in public/guides/ without .md, and the last part of the URL */
  id: string;
  title: string;
  summary: string;
  audience: Audience;
}

export const GUIDES: Guide[] = [
  { id: 'create-a-collection', title: 'Create a collection', summary: 'From a new set to published.', audience: 'brand' },
  { id: 'get-a-template-approved', title: 'Get a template approved', summary: 'Define a collectible, send it for review and publish it.', audience: 'brand' },
  { id: 'read-the-audit-log', title: 'Read the audit log', summary: 'Find who did what, and when.', audience: 'platform' },
  { id: 'using-help', title: 'Using Help', summary: 'Where the guides are and who sees them.', audience: 'everyone' },
];

/** Platform admins see every guide; brand users never see platform-admin procedures. */
export function visibleGuides(guides: Guide[], roles: string[], platformAdmin: boolean): Guide[] {
  const brandUser = roles.some((role) => role.startsWith('BRAND_'));
  return guides.filter(
    (guide) => platformAdmin || guide.audience === 'everyone' || (guide.audience === 'brand' && brandUser),
  );
}
