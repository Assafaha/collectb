/** Mirrors com.example.collectb.publiccatalog.web.PublicCatalogController. Public: no sign-in. */
export interface PublicBrand {
  brandId: string;
  name: string;
  description: string | null;
}

export interface PublicCollection {
  collectionId: string;
  brandId: string;
  name: string;
  description: string | null;
}

export interface PublicTemplate {
  templateId: string;
  displayName: string;
  rarity: string | null;
  editionSize: number;
  mediaUrl: string | null;
  traits?: Record<string, string>;
}

export interface CatalogPage<T> {
  items: T[];
  totalItems: number;
  totalPages: number;
}

export class NotPublicError extends Error {}

async function read<T>(path: string): Promise<T> {
  const response = await fetch(`/api/v1/catalog${path}`, { headers: { Accept: "application/json" } });
  // 400 is what an address that is not an id gets: for the visitor that is also "not there"
  if (response.status === 404 || response.status === 400) throw new NotPublicError();
  if (!response.ok) throw new Error(`Catalog failed with ${response.status}`);
  return (await response.json()) as T;
}

/** Reads a page, counted from 1 as the address does; one past the end gives the last. */
async function readPage<T>(path: string, page: number, size: number) {
  const at = (number: number) => read<CatalogPage<T>>(`${path}?page=${number - 1}&size=${size}`);
  const found = await at(page);
  const last = found.totalPages;
  return last > 0 && page > last ? { ...(await at(last)), page: last } : { ...found, page };
}

/** A page of brands, each with its released collections. */
export async function getBrandCollections(page: number) {
  const brands = await readPage<PublicBrand>("/brands", page, 10);
  const items = await Promise.all(
    brands.items.map(async (brand) => ({
      brand,
      collections: (await read<CatalogPage<PublicCollection>>(`/brands/${brand.brandId}/collections?size=100`)).items,
    })),
  );
  return { items, page: brands.page, totalPages: brands.totalPages };
}

/** One card with its collection. A card asked for under another collection is not there. */
export async function getCard(collectionId: string, templateId: string) {
  const [collection, template] = await Promise.all([
    read<PublicCollection>(`/collections/${encodeURIComponent(collectionId)}`),
    read<PublicTemplate & { collectionId: string }>(`/templates/${encodeURIComponent(templateId)}`),
  ]);
  if (template.collectionId !== collection.collectionId) throw new NotPublicError();
  return { collection, template };
}

export async function getCollection(collectionId: string, page: number) {
  const id = encodeURIComponent(collectionId);
  const [collection, templates] = await Promise.all([
    read<PublicCollection>(`/collections/${id}`),
    readPage<PublicTemplate>(`/collections/${id}/templates`, page, 24),
  ]);
  return { collection, templates };
}
