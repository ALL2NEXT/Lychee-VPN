export interface GrowthRow { date_key: string; new_users: number }

export interface TrafficRow { date_key: string; upload_bytes: number; download_bytes: number }

export interface ActivityRow { date_key: string; user_id: number | null }
