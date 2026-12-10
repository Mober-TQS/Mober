package pt.ua.tqs.mober.maintenance;

import org.springframework.data.jpa.repository.JpaRepository;

interface FaultReportRepository extends JpaRepository<FaultReport, Long> {
}
