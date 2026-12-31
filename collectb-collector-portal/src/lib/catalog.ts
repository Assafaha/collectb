import { getPacks } from "./packs";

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

export interface BrandFilters {
  /** Part of a brand's or a collection's name. */
  q?: string;
  brand?: string;
  /** Only collections that have packs on sale. */
  onSale?: boolean;
}

export type TemplateSort = "SET" | "NAME" | "RARITY" | "EDITION";

export interface TemplateFilters {
  q?: string;
  rarity?: string;
  sort?: TemplateSort;
}

async function read<T>(path: string): Promise<T> {
  const response = await fetch(`/api/v1/catalog${path}`, { headers: { Accept: "application/json" } });
  // 400 is what an address that is not an id gets: for the visitor that is also "not there"
  if (response.status === 404 || response.status === 400) throw new NotPublicError();
  if (!response.ok) throw new Error(`Catalog failed with ${response.status}`);
  return (await response.json()) as T;
}

/** Reads a page, counted from 1 as the address does; one past the end gives the last. */
async function readPage<T>(path: string, page: number, size: number) {
  const separator = path.includes("?") ? "&" : "?";
  const at = (number: number) => read<CatalogPage<T>>(`${path}${separator}page=${number - 1}&size=${size}`);
  const found = await at(page);
  const last = found.totalPages;
  return last > 0 && page > last ? { ...(await at(last)), page: last } : { ...found, page };
}

const BRANDS_PER_PAGE = 10;

const named = (name: string, q: string) => name.toLowerCase().includes(q.toLowerCase());

/** A brand's released collections; a name given narrows them. */
async function collectionsOf(brandId: string, q = "") {
  const search = q ? `&q=${encodeURIComponent(q)}` : "";
  return (await read<CatalogPage<PublicCollection>>(`/brands/${brandId}/collections?size=100${search}`)).items;
}

/** The brands a brand filter can offer. */
export async function getBrandOptions() {
  return (await read<CatalogPage<PublicBrand>>("/brands?size=100")).items;
}

/**
 * A page of brands, each with its released collections. A brand found by its own name keeps all of them; one found by a
 * collection's name keeps only the matching ones.
 */
export async function getBrandCollections(page: number, { q = "", brand, onSale }: BrandFilters = {}) {
  if (brand || onSale) return chosenBrandCollections(page, { q, brand, onSale });
  const brands = await readPage<PublicBrand>(q ? `/brands?q=${encodeURIComponent(q)}` : "/brands", page, BRANDS_PER_PAGE);
  const items = await Promise.all(
    brands.items.map(async (found) => ({
      brand: found,
      collections: await collectionsOf(found.brandId, named(found.name, q) ? "" : q),
    })),
  );
  return { items, page: brands.page, totalPages: brands.totalPages };
}

/**
 * One brand, or the brands with packs on sale, are few enough to read and narrow here. The list of packs holds at most 50.
 */
async function chosenBrandCollections(page: number, { q = "", brand, onSale }: BrandFilters) {
  const packs = onSale ? await getPacks() : undefined;
  const onSaleIds = packs && new Set(packs.map((pack) => pack.collectionId));
  const brandIds = brand ? [brand] : [...new Set(packs!.map((pack) => pack.brandId))];
  const found = await Promise.all(
    brandIds.map(async (id) => {
      try {
        const info = await read<PublicBrand>(`/brands/${encodeURIComponent(id)}`);
        const all = await collectionsOf(encodeURIComponent(id), named(info.name, q) ? "" : q);
        const collections = all.filter((collection) => !onSaleIds || onSaleIds.has(collection.collectionId));
        // a chosen brand with nothing released is still shown, unless something narrows it further
        const empty = !collections.length && (!!q || !!onSale);
        return empty ? undefined : { brand: info, collections };
      } catch (error) {
        if (error instanceof NotPublicError) return undefined;
        throw error;
      }
    }),
  );
  const matching = found
    .filter((group) => group !== undefined)
    .sort((a, b) => a.brand.name.localeCompare(b.brand.name));
  const totalPages = Math.ceil(matching.length / BRANDS_PER_PAGE);
  const at = Math.min(page, Math.max(totalPages, 1));
  return { items: matching.slice((at - 1) * BRANDS_PER_PAGE, at * BRANDS_PER_PAGE), page: at, totalPages };
}

/** The rarities a collection's cards can be narrowed to, highest first. */
export function getRarities(collectionId: string) {
  return read<string[]>(`/collections/${encodeURIComponent(collectionId)}/rarities`);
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

export async function getCollection(collectionId: string, page: number, filters: TemplateFilters = {}) {
  const id = encodeURIComponent(collectionId);
  const query = new URLSearchParams();
  if (filters.q) query.set("q", filters.q);
  if (filters.rarity) query.set("rarity", filters.rarity);
  if (filters.sort && filters.sort !== "SET") query.set("sort", filters.sort);
  const search = query.size ? `?${query}` : "";
  const [collection, templates] = await Promise.all([
    read<PublicCollection>(`/collections/${id}`),
    readPage<PublicTemplate>(`/collections/${id}/templates${search}`, page, 24),
  ]);
  return { collection, templates };
}
