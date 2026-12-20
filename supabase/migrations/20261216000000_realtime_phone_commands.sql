-- =====================================================================
-- Мгновенный «найди телефон» и «найди часы» через Supabase Realtime.
--
-- Раньше телефон забирал команды только при периодической синхронизации
-- (WorkManager раз в 15 минут, а в Doze — ещё реже). Теперь телефон
-- подписан на INSERT в phone_commands по WebSocket и получает команду
-- сразу. Старый путь через синхронизацию остаётся страховкой.
--
-- Доставка идёт по RLS: телефон видит только свои строки (user_id = auth.uid()).
-- Новая команда «найди часы» идёт через телефон: он просит часы подать голос
-- по Wearable Data Layer.
-- =====================================================================

alter table public.phone_commands drop constraint if exists phone_commands_kind_check;
alter table public.phone_commands
  add constraint phone_commands_kind_check check (kind in ('ring', 'find_watch'));

do $$
begin
  -- В настоящем Supabase публикация уже есть; на голом PostgreSQL в CI создаём её сами.
  if not exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
    create publication supabase_realtime;
  end if;
  if not exists (
    select 1
      from pg_publication_tables
     where pubname = 'supabase_realtime'
       and schemaname = 'public'
       and tablename = 'phone_commands'
  ) then
    alter publication supabase_realtime add table public.phone_commands;
  end if;
end
$$;
