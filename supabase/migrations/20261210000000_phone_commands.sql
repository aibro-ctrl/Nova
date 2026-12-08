-- =====================================================================
-- Команды телефону с компьютера: «найди телефон».
--
-- Компьютер не знает, где лежит телефон, и не может позвонить ему сам:
-- связь между устройствами уже есть только через аккаунт. Поэтому команда
-- кладётся строкой в эту таблицу, а телефон забирает её при следующей
-- синхронизации и выполняет — громко звонит и мигает экраном.
--
-- В строках нет ничего секретного: вид команды и подпись, кто попросил.
-- Содержимое записей здесь не хранится, поэтому строки не шифруются —
-- иначе телефон не смог бы прочитать команду до ввода пароля.
-- =====================================================================

create table if not exists public.phone_commands (
  id uuid primary key,
  user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
  -- Пока одна команда — «позвони»; список расширяемый, проверка не даст опечаток.
  kind text not null check (kind in ('ring')),
  note text not null default '' check (char_length(note) <= 120),
  consumed_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted boolean not null default false,
  server_updated_at timestamptz not null default clock_timestamp()
);

create index if not exists phone_commands_user_idx on public.phone_commands (user_id, server_updated_at);

drop trigger if exists nova_sync_guard on public.phone_commands;
create trigger nova_sync_guard before insert or update on public.phone_commands
  for each row execute function public.nova_sync_guard();

alter table public.phone_commands enable row level security;
revoke all on public.phone_commands from anon;
grant select, insert, update, delete on public.phone_commands to authenticated;

drop policy if exists phone_commands_select_own on public.phone_commands;
create policy phone_commands_select_own on public.phone_commands
  for select to authenticated using (user_id = (select auth.uid()));

drop policy if exists phone_commands_insert_own on public.phone_commands;
create policy phone_commands_insert_own on public.phone_commands
  for insert to authenticated with check (user_id = (select auth.uid()));

drop policy if exists phone_commands_update_own on public.phone_commands;
create policy phone_commands_update_own on public.phone_commands
  for update to authenticated using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

drop policy if exists phone_commands_delete_own on public.phone_commands;
create policy phone_commands_delete_own on public.phone_commands
  for delete to authenticated using (user_id = (select auth.uid()));

-- Старые команды не нужны: телефон забирает их сразу, а вчерашнее «позвони» будить не должно.
create or replace function public.phone_commands_cleanup()
returns void
language sql
security definer
set search_path = ''
as $$
  delete from public.phone_commands
   where created_at < now() - interval '1 day'
     and (consumed_at is not null or deleted);
$$;

revoke all on function public.phone_commands_cleanup() from public;
