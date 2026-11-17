from collections.abc import Mapping

from rest_framework import serializers

from .models import Place


class PlaceSerializer(serializers.ModelSerializer):
    class Meta:
        model = Place

        fields = [
            "id",
            "name",
            "address",
            "latitude",
            "longitude",
            "radius_m",
            "is_active",
            "created_at",
            "updated_at",
        ]

        read_only_fields = [
            "id",
            "created_at",
            "updated_at",
        ]

    def to_internal_value(self, data):
        if isinstance(data, Mapping):
            allowed_fields = {
                "name",
                "address",
                "latitude",
                "longitude",
                "radius_m",
                "is_active",
            }

            unexpected_fields = set(data) - allowed_fields

            if unexpected_fields:
                raise serializers.ValidationError(
                    {
                        field: "Este campo não pode ser enviado."
                        for field in sorted(unexpected_fields)
                    }
                )

        return super().to_internal_value(data)

    def validate_name(self, value):
        value = value.strip()

        if not value:
            raise serializers.ValidationError(
                "Informe o nome do local."
            )

        return value