-- =====================================================================
-- Профиль пользователя: имя владельца, город, день рождения и возраст.
--
-- Клиент (3.12.0) ездит этими полями в public.profiles, но колонок на сервере
-- не было: PostgREST отвечал PGRST204 «Could not find the 'age_years' column»,
-- и синхронизация профиля обрывалась целиком — вместе с именем ассистента и
-- выбранной моделью. Поля необязательные: старый клиент их просто не присылает.
-- С 3.12.0 клиент дополнительно сам пропускает колонки, которых нет на сервере,
-- поэтому такая рассинхронизация больше не роняет синхронизацию целиком.
-- =====================================================================

alter table public.profiles
  add column if not exists user_name text check (user_name is null or char_length(user_name) <= 60);

alter table public.profiles
  add column if not exists city text check (city is null or char_length(city) <= 80);

alter table public.profiles
  add column if not exists birthday text check (birthday is null or char_length(birthday) <= 16);

alter table public.profiles
  add column if not exists age_years int check (age_years is null or age_years between 0 and 120);

comment on column public.profiles.user_name is 'Как зовут владельца: обращение по имени и в роде';
comment on column public.profiles.city is 'Город из профиля: погода и новости без геолокации';
comment on column public.profiles.birthday is 'День рождения в виде ММ-ДД или ГГГГ-ММ-ДД (норма Nova)';
comment on column public.profiles.age_years is 'Возраст в годах, если год рождения не назван';
