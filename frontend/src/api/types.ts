export type Role = 'RIDER' | 'DRIVER';

export interface SessionUser {
  userId: number;
  email: string;
  role: Role | null;
  onboardingCompleted: boolean;
}

export interface RiderProfile {
  id: number;
  name: string;
  email: string;
  phone: string;
}

export interface DriverProfile {
  id: number;
  name: string;
  email: string;
  phone: string;
  available: boolean;
}

export type Profile = RiderProfile | DriverProfile;
