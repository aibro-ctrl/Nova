-- =====================================================================
-- Журнал здоровья: отдельная таблица вместо строк «заметок».
--
-- До этой миграции шаги, сон, пульс и вода ехали строками public.notes с
-- меткой «nova:health:1|…» в тексте: так сделали, когда отдельной таблицы не
-- было, иначе сервер отвечал 404 и синхронизация здоровья молча падала.
-- Теперь у журнала своя таблица: заметки остаются заметками, а строки
-- здоровья не мешают им ни в списке, ни в поиске, ни в шифровании.
--
-- Устройства со старой версией продолжают писать в notes — их строки клиент
-- по-прежнему понимает и переносит сюда при следующем обмене (см. HabitStore).
--
-- Колонки с данными необязательны: при включённом шифровании всё содержимое
-- уезжает в enc, а kind/name/amount/at остаются NULL — как у остальных таблиц.
-- =====================================================================

create table if not exists public.habits (
  id uuid primary key,
  user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
  kind text check (char_length(kind) <= 40),
  name text check (char_length(name) <= 200),
  amount double precision,
  at timestamptz,
  enc text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted boolean not null default false,
  server_updated_at timestamptz not null default clock_timestamp()
);

create index if not exists habits_user_sync_idx on public.habits (user_id, server_updated_at);
-- Графики читают «шаги за месяц»: выборка по виду записи и времени.
create index if not exists habits_kind_at_idx on public.habits (user_id, kind, at desc);

drop trigger if exists nova_sync_guard on public.habits;
create trigger nova_sync_guard before insert or update on public.habits
  for each row execute function public.nova_sync_guard();

alter table public.habits enable row level security;
revoke all on public.habits from anon;
grant select, insert, update, delete on public.habits to authenticated;

drop policy if exists habits_select_own on public.habits;
create policy habits_select_own on public.habits
  for select to authenticated using (user_id = (select auth.uid()));

drop policy if exists habits_insert_own on public.habits;
create policy habits_insert_own on public.habits
  for insert to authenticated with check (user_id = (select auth.uid()));

drop policy if exists habits_update_own on public.habits;
create policy habits_update_own on public.habits
  for update to authenticated using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

drop policy if exists habits_delete_own on public.habits;
create policy habits_delete_own on public.habits
  for delete to authenticated using (user_id = (select auth.uid()));
