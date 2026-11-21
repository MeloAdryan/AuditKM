from django.db import IntegrityError
from django.db.models import F, Q, Value
from django.db.models.functions import Concat
from rest_framework import mixins, status, viewsets
from rest_framework.decorators import action
from rest_framework.parsers import FormParser, MultiPartParser
from rest_framework.response import Response
from django.http import FileResponse
from rest_framework.exceptions import NotFound, PermissionDenied
from .audit_report import AuditReportInput, generate_report, point_inventory, report_data
from .geofence import evaluate_trip_progress

from accounts.models import User
from places.models import Place
from vehicles.models import Vehicle
from .models import RouteReference, Trip
from .route_comparison import compare_outbound_route
from .route_reference import approve_outbound_reference, reference_data
from .permissions import TripPermission
from .serializers import (
    TripFinishSerializer,
    TripSerializer,
    TripStartSerializer,
)
from .services import finish_trip, start_trip


class TripViewSet(
    mixins.ListModelMixin,
    mixins.RetrieveModelMixin,
    mixins.CreateModelMixin,
    viewsets.GenericViewSet,
):
    serializer_class = TripSerializer
    permission_classes = [TripPermission]

    def get_queryset(self):
        user = self.request.user

        queryset = Trip.objects.select_related(
            "driver",
            "vehicle",
        ).order_by("-created_at", "-id")

        if not user.is_authenticated:
            return queryset.none()

        if user.is_superuser:
            return queryset

        if user.role in {
            User.Role.ADMIN,
            User.Role.MANAGER,
        }:
            return queryset

        if user.role == User.Role.DRIVER:
            return queryset.filter(driver=user)

        return queryset.none()

    @action(detail=False, methods=["get"], url_path="planning-options")
    def planning_options(self, request):
        user = request.user
        if not user.is_superuser and user.role not in {
            User.Role.ADMIN,
            User.Role.MANAGER,
        }:
            raise PermissionDenied("Seu perfil não pode planejar viagens.")

        kind = request.query_params.get("kind")
        search = request.query_params.get("q", "").strip()[:150]

        if kind not in {"drivers", "vehicles", "places"}:
            return Response(
                {"detail": "Tipo de cadastro inválido."},
                status=status.HTTP_400_BAD_REQUEST,
            )

        if len(search) < 2:
            return Response([])

        if kind == "drivers":
            drivers = (
                User.objects.filter(role=User.Role.DRIVER, is_active=True)
                .annotate(full_name=Concat("first_name", Value(" "), "last_name"))
                .filter(
                    Q(username__icontains=search)
                    | Q(full_name__icontains=search)
                )
                .order_by("username", "pk")[:15]
            )
            return Response([
                {
                    "id": driver.pk,
                    "label": (
                        f"{driver.get_full_name()} ({driver.username})"
                        if driver.get_full_name()
                        else driver.username
                    ),
                }
                for driver in drivers
            ])

        if kind == "vehicles":
            vehicles = (
                Vehicle.objects.filter(status=Vehicle.Status.ACTIVE)
                .filter(
                    Q(plate__icontains=search)
                    | Q(model__icontains=search)
                    | Q(brand__icontains=search)
                )
                .order_by("plate", "pk")[:15]
            )
            return Response([
                {
                    "id": vehicle.pk,
                    "label": f"{vehicle.plate} · {vehicle.brand} {vehicle.model}",
                }
                for vehicle in vehicles
            ])

        places = (
            Place.objects.filter(is_active=True)
            .filter(Q(name__icontains=search) | Q(address__icontains=search))
            .order_by("name", "pk")[:15]
        )
        return Response([
            {
                "id": place.pk,
                "label": f"{place.name} · {place.address}" if place.address else place.name,
            }
            for place in places
        ])


    @action(detail=True, methods=["get"], url_path="start-vehicles")
    def start_vehicles(self, request, pk=None):
        trip = self.get_object()
        if request.user.role != User.Role.DRIVER or trip.driver_id != request.user.pk:
            raise PermissionDenied("Somente o motorista responsável pode escolher o veículo.")
        if trip.status != Trip.Status.PLANNED:
            return Response({"results": []})
        busy_vehicles = Trip.objects.filter(status=Trip.Status.IN_PROGRESS).values("vehicle_id")
        vehicles = Vehicle.objects.filter(status=Vehicle.Status.ACTIVE).exclude(pk__in=busy_vehicles)
        return Response({"results": list(vehicles.values("id", "plate", "brand", "model", "current_km"))})

    @action(
        detail=True,
        methods=["post"],
        parser_classes=[MultiPartParser, FormParser],
    )
    def start(self, request, pk=None):
        trip = self.get_object()

        serializer = TripStartSerializer(data=request.data)
        serializer.is_valid(raise_exception=True)

        try:
            trip = start_trip(
                trip_id=trip.pk,
                actor_id=request.user.pk,
                start_km=serializer.validated_data["start_km"],
                vehicle_id=serializer.validated_data.get("vehicle_id"),
                photo=serializer.validated_data["start_odometer_photo"],
            )
        except IntegrityError:
            return Response(
                {
                    "detail": (
                        "Não foi possível iniciar por um conflito de dados. "
                        "Consulte a viagem novamente."
                    )
                },
                status=status.HTTP_409_CONFLICT,
            )

        return Response(
            self.get_serializer(trip).data,
            status=status.HTTP_200_OK,
        )

    @action(
        detail=True,
        methods=["post"],
        parser_classes=[MultiPartParser, FormParser],
    )
    def finish(self, request, pk=None):
        trip = self.get_object()

        serializer = TripFinishSerializer(data=request.data)
        serializer.is_valid(raise_exception=True)

        try:
            trip = finish_trip(
                trip_id=trip.pk,
                actor_id=request.user.pk,
                end_km=serializer.validated_data["end_km"],
                finish_operation_id=serializer.validated_data.get("finish_operation_id"),
                captured_at=serializer.validated_data.get("captured_at"),
                photo=serializer.validated_data["end_odometer_photo"],
            )
        except IntegrityError:
            return Response(
                {
                    "detail": (
                        "Não foi possível finalizar por um conflito de dados. "
                        "Consulte a viagem novamente."
                    )
                },
                status=status.HTTP_409_CONFLICT,
            )

        return Response(
            self.get_serializer(trip).data,
            status=status.HTTP_200_OK,
        )

    @action(
        detail=True,
        methods=["get"],
        url_path=r"odometer-photo/(?P<stage>start|end)",
        url_name="odometer-photo",
    )
    def odometer_photo(self, request, pk=None, stage=None):
        trip = self.get_object()

        if stage == "start":
            photo = trip.start_odometer_photo
        elif stage == "end":
            photo = trip.end_odometer_photo
        else:
            raise NotFound("Tipo de foto inválido.")

        if not photo or not photo.name:
            raise NotFound("Esta viagem não possui a foto solicitada.")

        return self.odometer_file(photo.storage, photo.name)

    @staticmethod
    def odometer_file(storage, name):
        try:
            photo_file = storage.open(name, "rb")
        except FileNotFoundError as error:
            raise NotFound(
                "O arquivo da foto não foi encontrado."
            ) from error

        response = FileResponse(
            photo_file,
            as_attachment=False,
            filename=name.rsplit("/", 1)[-1],
        )
        response["Cache-Control"] = "private, no-store"
        response["X-Content-Type-Options"] = "nosniff"

        return response

    @action(
        detail=True,
        methods=["get"],
        url_path="progress",
    )
    def progress(self, request, pk=None):
        trip = self.get_object()
        return Response(evaluate_trip_progress(trip))

    @action(detail=True, methods=["get", "post"], url_path="route-reference")
    def route_reference(self, request, pk=None):
        user = request.user
        if not user.is_superuser and user.role not in {User.Role.ADMIN, User.Role.MANAGER}:
            raise PermissionDenied("Somente administradores e gestores podem acessar referências.")

        trip = self.get_object()

        if request.method == "POST":
            reference, created = approve_outbound_reference(trip.pk, user)
            return Response(
                reference_data(reference),
                status=status.HTTP_201_CREATED if created else status.HTTP_200_OK,
            )

        reference = RouteReference.objects.filter(
            origin_place_id=trip.origin_place_id,
            destination_place_id=trip.destination_place_id,
        ).order_by("-id").first()

        if reference is None:
            raise NotFound("Ainda não existe uma referência aprovada para este percurso.")

        return Response(reference_data(reference))

    @action(detail=True, methods=["get"], url_path="route-comparison")
    def route_comparison(self, request, pk=None):
        user = request.user
        if not user.is_superuser and user.role not in {User.Role.ADMIN, User.Role.MANAGER}:
            raise PermissionDenied("Somente administradores e gestores podem comparar percursos.")

        return Response(compare_outbound_route(self.get_object()))

    def audit_trip(self, request):
        user = request.user
        if not user.is_superuser and user.role not in {User.Role.ADMIN, User.Role.MANAGER}:
            raise PermissionDenied("Somente administradores e gestores podem acessar relatórios.")
        return self.get_object()

    @action(detail=True, methods=["get", "post"], url_path="audit-reports")
    def audit_reports(self, request, pk=None):
        trip = self.audit_trip(request)

        if request.method == "POST":
            payload = AuditReportInput(data=request.data)
            payload.is_valid(raise_exception=True)
            report, created = generate_report(
                trip.pk, request.user, payload.validated_data["justification"],
            )
            return Response(
                report_data(report, point_inventory(trip), include_snapshot=True),
                status=status.HTTP_201_CREATED if created else status.HTTP_200_OK,
            )

        inventory = point_inventory(trip)
        reports = trip.audit_reports.select_related("generated_by").annotate(
            inventory_count=F("snapshot__point_inventory__count"),
            inventory_last_id=F("snapshot__point_inventory__last_id"),
        ).values(
            "version", "generated_at", "generated_by__username",
            "inventory_count", "inventory_last_id",
        )
        page = self.paginate_queryset(reports)
        data = [
            {
                "version": row["version"],
                "generated_at": row["generated_at"],
                "generated_by": row["generated_by__username"],
                "received_points": row["inventory_count"],
                "has_new_points": (
                    row["inventory_count"] != inventory["count"]
                    or row["inventory_last_id"] != inventory["last_id"]
                ),
            }
            for row in (reports if page is None else page)
        ]
        return Response(data) if page is None else self.get_paginated_response(data)

    @action(detail=True, methods=["get"], url_path=r"audit-reports/(?P<version>[0-9]{1,9})")
    def audit_report_detail(self, request, pk=None, version=None):
        trip = self.audit_trip(request)
        report = trip.audit_reports.select_related("generated_by").filter(version=version).first()
        if report is None:
            raise NotFound("Versão do relatório não encontrada.")

        return Response(report_data(report, point_inventory(trip), include_snapshot=True))

    @action(
        detail=True,
        methods=["get"],
        url_path=r"audit-reports/(?P<version>[0-9]{1,9})/photos/(?P<stage>start|end)",
    )
    def audit_report_photo(self, request, pk=None, version=None, stage=None):
        trip = self.audit_trip(request)
        report = trip.audit_reports.filter(version=version).first()
        if report is None:
            raise NotFound("Versão do relatório não encontrada.")

        name = report.snapshot.get("photo_names", {}).get(stage)
        if not name:
            raise NotFound("A versão não possui esta foto.")

        photo = trip.start_odometer_photo if stage == "start" else trip.end_odometer_photo
        return self.odometer_file(photo.storage, name)
