import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { CatalogStore, ReviewTarget } from './catalog-store';
import { ReviewDialog } from './review-dialog';

describe('ReviewDialog', () => {
  const template = {
    templateId: 't1', collectionId: 'c1', displayName: 'Charizard',
  } as unknown as ReviewTarget['item'];

  function setup() {
    const store = {
      reviewDialog: signal<ReviewTarget | null>({ kind: 'template', item: template as never, decision: 'APPROVE' }),
      reviewTemplate: vi.fn(),
      reviewCollection: vi.fn(),
    };
    TestBed.configureTestingModule({ providers: [{ provide: CatalogStore, useValue: store }] });
    const fixture = TestBed.createComponent(ReviewDialog);
    fixture.detectChanges();
    return { store, component: fixture.componentInstance };
  }

  it('approves with no comment and closes', () => {
    const { store, component } = setup();

    component.decide('APPROVE');

    expect(store.reviewTemplate).toHaveBeenCalledWith(template, 'APPROVE', null);
    expect(store.reviewDialog()).toBeNull();
  });

  it('will not request changes without a comment, and sends the trimmed comment when there is one', () => {
    const { store, component } = setup();

    component.decide('REQUEST_CHANGES');
    expect(store.reviewTemplate).not.toHaveBeenCalled();
    expect(store.reviewDialog()).not.toBeNull();

    component.comment = '  Needs a rarity  ';
    component.decide('REQUEST_CHANGES');
    expect(store.reviewTemplate).toHaveBeenCalledWith(template, 'REQUEST_CHANGES', 'Needs a rarity');
    expect(store.reviewDialog()).toBeNull();
  });
});
