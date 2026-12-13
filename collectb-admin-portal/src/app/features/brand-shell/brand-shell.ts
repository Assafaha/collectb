import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { BrandPortalApiService } from '../../core/api.service';
import { Brand } from '../../core/models';

/** Frame of every brand screen: who the brand is, and a tab per section. The sections are child
 *  routes, so each keeps its own address. The API decides what each caller may see in them. */
@Component({
  selector: 'app-brand-shell',
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: './brand-shell.html',
  styleUrl: './brand-shell.scss',
})
export class BrandShell implements OnInit {
  private readonly api = inject(BrandPortalApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);

  brandId = '';
  readonly brand = signal<Brand | null>(null);

  readonly sections = [
    { path: 'catalog', label: 'Catalog', icon: 'pi-box' },
    { path: 'rarities', label: 'Rarities', icon: 'pi-star' },
    { path: 'packs', label: 'Packs', icon: 'pi-gift' },
    { path: '', label: 'Team access', icon: 'pi-users' },
  ];

  ngOnInit(): void {
    this.route.paramMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => {
      this.brandId = params.get('brandId') ?? '';
      this.brand.set(null);
      this.api.getBrand(this.brandId).subscribe({
        next: (brand) => this.brand.set(brand),
        // The section below reports its own failure; the tabs stay usable.
        error: () => this.brand.set(null),
      });
    });
  }
}
