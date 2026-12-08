-- =====================================================================
-- Профиль: размеры для поиска товаров — обувь, верх и низ одежды.
--
-- Клиент присылает их вместе с остальным профилем (public.profiles), поэтому
-- без колонок PostgREST снова ответил бы PGRST204 и отверг строку целиком.
-- Поля необязательные: у кого размеров нет — Нова спросит один раз и запомнит.
--
-- Размер хранится строкой, а не числом: у одежды это «M» и «48-50», у обуви —
-- «42,5» или «270» по стельке. Приводить это к числу значило бы терять данные.
-- =====================================================================

alter table public.profiles
  add column if not exists shoe_size text check (shoe_size is null or char_length(shoe_size) <= 16);

alter table public.profiles
  add column if not exists top_size text check (top_size is null or char_length(top_size) <= 16);

alter table public.profiles
  add column if not exists bottom_size text check (bottom_size is null or char_length(bottom_size) <= 16);

comment on column public.profiles.shoe_size is 'Размер обуви из профиля: 42, 42,5 или 270 (по стельке)';
comment on column public.profiles.top_size is 'Размер верха одежды: S, M, L или 48';
comment on column public.profiles.bottom_size is 'Размер низа одежды: 46, 48 или M';
