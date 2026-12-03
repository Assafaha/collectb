import { CatalogCollection, CatalogTemplate } from '../../core/models';
import { CatalogStore } from './catalog-store';

/** One thing a user can do with a row. The first enabled action of a row is shown as its button, the rest in a menu. */
export interface RowAction {
  label: string;
  icon?: string;
  severity?: 'secondary' | 'danger' | 'warn';
  disabled?: boolean;
  /** Why the action is unavailable, shown as a tooltip. */
  hint?: string;
  /** Marks the review and publish steps, which are the only ones in the review queue. */
  kind?: 'review' | 'publish';
  run: () => void;
}

const EDITABLE = ['DRAFT', 'CHANGES_REQUESTED'];
const OWN_CONTENT_HINT = 'You created or last edited this, so someone else must review it.';
const STEP_UP_HINT = 'Requires recent MFA step-up authentication.';

/** The actions allowed on a collection for the signed-in user; the same permission and state rules as the API. */
export function collectionActions(store: CatalogStore, collection: CatalogCollection): RowAction[] {
  const actions: RowAction[] = [];
  const status = collection.releaseStatus;
  if (EDITABLE.includes(status) && store.can('COLLECTION:UPDATE') && store.canEditBrand()) {
    actions.push({ label: 'Edit', icon: 'pi pi-pencil', severity: 'secondary', run: () => store.openCollectionForm(collection) });
  }
  if (EDITABLE.includes(status) && store.can('COLLECTION:SUBMIT_FOR_REVIEW') && store.canEditBrand()) {
    actions.push({ label: 'Submit for review', icon: 'pi pi-send', run: () => store.collectionAction(collection, 'submit-for-review') });
  }
  if (status === 'READY_FOR_REVIEW' && store.can('COLLECTION:WITHDRAW_FROM_REVIEW')) {
    actions.push({ label: 'Withdraw from review', icon: 'pi pi-undo', severity: 'secondary',
      run: () => store.collectionAction(collection, 'withdraw-from-review') });
  }
  if (status === 'READY_FOR_REVIEW' && store.can('COLLECTION:APPROVE')) {
    const own = store.isOwnContent(collection);
    const blocked = own || !store.hasStepUp();
    const hint = own ? OWN_CONTENT_HINT : STEP_UP_HINT;
    actions.push({ label: 'Review…', kind: 'review', icon: 'pi pi-check-square', disabled: blocked, hint: blocked ? hint : undefined,
      run: () => store.openReview({ kind: 'collection', item: collection, decision: 'APPROVE' }) });
  }
  if (status === 'APPROVED' && store.can('COLLECTION:PUBLISH')) {
    actions.push({ label: 'Publish', kind: 'publish', icon: 'pi pi-cloud-upload', disabled: !store.hasStepUp(),
      hint: store.hasStepUp() ? undefined : STEP_UP_HINT, run: () => store.collectionAction(collection, 'publish') });
  }
  if (status === 'PUBLISHED' && store.can('COLLECTION:RETIRE')) {
    actions.push({ label: 'Retire', icon: 'pi pi-ban', severity: 'warn', disabled: !store.hasStepUp(),
      hint: store.hasStepUp() ? undefined : STEP_UP_HINT, run: () => store.collectionAction(collection, 'retire') });
  }
  if (status === 'DRAFT' && store.can('COLLECTION:DELETE')) {
    actions.push({ label: 'Delete', icon: 'pi pi-trash', severity: 'danger',
      run: () => store.confirmDelete('collection', collection.name, () => store.deleteCollection(collection)) });
  }
  return actions;
}

/** The actions allowed on a template for the signed-in user. */
export function templateActions(store: CatalogStore, template: CatalogTemplate): RowAction[] {
  const actions: RowAction[] = [];
  const status = template.publishStatus;
  if (EDITABLE.includes(status) && store.can('TEMPLATE:UPDATE') && store.canEditBrand()) {
    actions.push({ label: 'Edit', icon: 'pi pi-pencil', severity: 'secondary', run: () => store.openTemplateForm('edit', template) });
  }
  if (EDITABLE.includes(status) && store.can('TEMPLATE:SUBMIT_FOR_REVIEW') && store.canEditBrand()) {
    actions.push({ label: 'Submit for review', icon: 'pi pi-send', run: () => store.templateAction(template, 'submit-for-review') });
  }
  if (status === 'READY_FOR_REVIEW' && store.can('TEMPLATE:WITHDRAW_FROM_REVIEW')) {
    actions.push({ label: 'Withdraw from review', icon: 'pi pi-undo', severity: 'secondary',
      run: () => store.templateAction(template, 'withdraw-from-review') });
  }
  if (status === 'READY_FOR_REVIEW' && store.can('TEMPLATE:APPROVE')) {
    const own = store.isOwnContent(template);
    const blocked = own || !store.hasStepUp();
    const hint = own ? OWN_CONTENT_HINT : STEP_UP_HINT;
    actions.push({ label: 'Review…', kind: 'review', icon: 'pi pi-check-square', disabled: blocked, hint: blocked ? hint : undefined,
      run: () => store.openReview({ kind: 'template', item: template, decision: 'APPROVE' }) });
  }
  if (status === 'APPROVED' && store.can('TEMPLATE:PUBLISH')) {
    actions.push({ label: 'Publish', kind: 'publish', icon: 'pi pi-cloud-upload', disabled: !store.hasStepUp(),
      hint: store.hasStepUp() ? undefined : STEP_UP_HINT, run: () => store.templateAction(template, 'publish') });
  }
  if (status === 'PUBLISHED' && store.can('TEMPLATE:RETIRE')) {
    actions.push({ label: 'Retire', icon: 'pi pi-ban', severity: 'warn', disabled: !store.hasStepUp(),
      hint: store.hasStepUp() ? undefined : STEP_UP_HINT, run: () => store.templateAction(template, 'retire') });
  }
  if (store.can('TEMPLATE:CLONE') && store.canEditBrand()) {
    actions.push({ label: 'Clone', icon: 'pi pi-copy', severity: 'secondary', run: () => store.openTemplateForm('clone', template) });
  }
  actions.push({ label: 'View details', icon: 'pi pi-eye', severity: 'secondary', run: () => store.templateDetails.set(template) });
  if (status === 'DRAFT' && store.can('TEMPLATE:DELETE')) {
    actions.push({ label: 'Delete', icon: 'pi pi-trash', severity: 'danger',
      run: () => store.confirmDelete('template', template.displayName, () => store.deleteTemplate(template)) });
  }
  return actions;
}

/** The review/publish actions of a row: what the review queue offers. */
export const queueActions = (actions: RowAction[]): RowAction[] => actions.filter((action) => action.kind);
