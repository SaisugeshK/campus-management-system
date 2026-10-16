export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface RoleView {
  code: string;
  name: string;
  departmentId: string | null;
  departmentName: string | null;
}

export interface Me {
  id: string;
  email: string;
  displayName: string;
  phone: string | null;
  timezone: string | null;
  emailVerified: boolean;
  roles: RoleView[];
  permissions: string[];
  links: Record<string, any>;
  environment: string;
  institutionTimezone: string;
  currency: string;
}

export interface Department {
  id: string;
  code: string;
  name: string;
  kind: string;
  campusId: string | null;
  active: boolean;
  version: number;
}
