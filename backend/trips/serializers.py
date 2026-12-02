from django.core.exceptions import ValidationError as DjangoValidationError
from rest_framework import serializers

from accounts.models import User
from vehicles.models import Vehicle
from .models import Trip
from places.models import Place


class TripSerializer(serializers.ModelSerializer):
    driver = serializers.PrimaryKeyRelatedField(
        queryset=User.objects.filter(
            role=User.Role.DRIVER,
            is_active=True,
        )
    )

    vehicle = serializers.PrimaryKeyRelatedField(
        queryset=Vehicle.objects.filter(
            status=Vehicle.Status.ACTIVE,
        )
    )

    driver_username = serializers.CharField(
        source="driver.username",
        read_only=True,
    )

    vehicle_plate = serializers.CharField(
        source="vehicle.plate",
        read_only=True,
    )
    origin = serializers.CharField(
        max_length=255,
        required=False,
    )
    destination = serializers.CharField(
        max_length=255,
        required=False,
    )
    origin_place = serializers.PrimaryKeyRelatedField(
        queryset=Place.objects.filter(is_active=True),
        required=False,
    )
    destination_place = serializers.PrimaryKeyRelatedField(
        queryset=Place.objects.filter(is_active=True),
        required=False,
    )

    traveled_km = serializers.IntegerField(read_only=True)
   
    class Meta:
        model = Trip

        fields = [
            "id",
            "driver",
            "driver_username",
            "vehicle",
            "vehicle_plate",
            "origin",
            "destination",
            "origin_place",
            "destination_place",
            "notes",
            "status",
            "start_km",
            "end_km",
            "started_at",
            "ended_at",
            "traveled_km",
            "created_at",
            "updated_at",
            "place_snapshot",
            "finish_operation_id"
        ]

        read_only_fields = [
            "id",
            "status",
            "start_km",
            "end_km",
            "started_at",
            "ended_at",
            "created_at",
            "updated_at",
            "place_snapshot",
            "finish_operation_id"
        ]

    def validate(self, attrs):
        allowed_fields = {
            "driver",
            "vehicle",
            "origin",
            "destination",
            "origin_place",
            "destination_place",
            "notes",
        }

        unexpected_fields = set(self.initial_data) - allowed_fields

        if unexpected_fields:
            raise serializers.ValidationError(
                {
                    field: "Este campo não pode ser enviado no planejamento."
                    for field in sorted(unexpected_fields)
                }
            )

        origin_place = attrs.get("origin_place")
        destination_place = attrs.get("destination_place")

        if origin_place is not None and destination_place is None:
            raise serializers.ValidationError(
                {"destination_place": "Selecione também o local de destino."}
            )

        if destination_place is not None and origin_place is None:
            raise serializers.ValidationError(
                {"origin_place": "Selecione também o local de origem."}
            )

        if origin_place is not None and destination_place is not None:
            attrs["origin"] = origin_place.name
            attrs["destination"] = destination_place.name
            return attrs

        missing_fields = {
            field: "Informe este campo ou selecione os dois locais cadastrados."
            for field in ("origin", "destination")
            if field not in attrs
        }

        if missing_fields:
            raise serializers.ValidationError(missing_fields)

        return attrs

    def create(self, validated_data):
        origin_place = validated_data.get("origin_place")
        destination_place = validated_data.get("destination_place")

        if origin_place is not None and destination_place is not None:
            validated_data["place_snapshot"] = {
                side: {
                    "latitude": str(place.latitude),
                    "longitude": str(place.longitude),
                    "radius_m": place.radius_m,
                }
                for side, place in (
                    ("origin", origin_place),
                    ("destination", destination_place),
                )
            }

        trip = Trip(
            **validated_data,
            status=Trip.Status.PLANNED,
        )

        try:
            trip.full_clean()
        except DjangoValidationError as exc:
            if hasattr(exc, "message_dict"):
                raise serializers.ValidationError(
                    exc.message_dict
                ) from exc

            raise serializers.ValidationError(
                {"detail": exc.messages}
            ) from exc

        trip.save()

        return trip


class TripStartSerializer(serializers.Serializer):
    vehicle_id = serializers.IntegerField(min_value=1, required=False)
    start_km = serializers.IntegerField(
        min_value=0,
        required=True,
    )

    start_odometer_photo = serializers.ImageField(
        required=True,
        allow_empty_file=False,
    )

    def validate_start_odometer_photo(self, value):
        if value.size > 10 * 1024 * 1024:
            raise serializers.ValidationError(
                "A foto deve ter no máximo 10 MB."
            )

        if value.image.format not in {"JPEG", "PNG"}:
            raise serializers.ValidationError(
                "Envie uma imagem JPEG ou PNG."
            )

        return value

    def validate(self, attrs):
        allowed_fields = {
            "start_km",
            "start_odometer_photo",
            "vehicle_id",
        }

        unexpected_fields = set(self.initial_data) - allowed_fields

        if unexpected_fields:
            raise serializers.ValidationError(
                {
                    field: "Este campo não pode ser enviado no início da viagem."
                    for field in sorted(unexpected_fields)
                }
            )

        return attrs


class TripFinishSerializer(serializers.Serializer):
    finish_operation_id = serializers.UUIDField(required=False)
    captured_at = serializers.DateTimeField(required=False)

    end_km = serializers.IntegerField(
        min_value=0,
        required=True,
    )

    end_odometer_photo = serializers.ImageField(
        required=True,
        allow_empty_file=False,
    )

    def validate_end_odometer_photo(self, value):
        if value.size > 10 * 1024 * 1024:
            raise serializers.ValidationError(
                "A foto deve ter no máximo 10 MB."
            )

        if value.image.format not in {"JPEG", "PNG"}:
            raise serializers.ValidationError(
                "Envie uma imagem JPEG ou PNG."
            )

        return value

    def validate(self, attrs):
        allowed_fields = {
            "end_km",
            "end_odometer_photo",
            "finish_operation_id",
            "captured_at",
        }

        unexpected_fields = set(self.initial_data) - allowed_fields

        if unexpected_fields:
            raise serializers.ValidationError(
                {
                    field: "Este campo não pode ser enviado na finalização."
                    for field in sorted(unexpected_fields)
                }
            )

        return attrs
