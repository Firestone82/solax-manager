import { Routes } from '@angular/router';

export const routes: Routes = [
  {
    path: '',
    title: 'Domácí elektrárna',
    loadComponent: () => import('./pages/overview/overview.page').then((m) => m.OverviewPage),
  },
  {
    path: 'statistiky',
    title: 'Statistiky – Domácí elektrárna',
    loadComponent: () => import('./pages/stats/stats.page').then((m) => m.StatsPage),
  },
  {
    path: 'reporty',
    title: 'Měsíční reporty – Domácí elektrárna',
    loadComponent: () => import('./pages/reports/reports.page').then((m) => m.ReportsPage),
  },
  {
    path: 'moduly',
    title: 'Automatizace – Domácí elektrárna',
    loadComponent: () => import('./pages/modules/modules.page').then((m) => m.ModulesPage),
  },
  { path: '**', redirectTo: '' },
];
