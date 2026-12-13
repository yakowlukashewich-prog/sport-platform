CREATE INDEX sport_profile_views_by_time ON sport_profile_views(viewed_at DESC, id DESC);
CREATE INDEX sport_profile_views_by_athlete ON sport_profile_views(athlete_id, viewed_at DESC, id DESC);
